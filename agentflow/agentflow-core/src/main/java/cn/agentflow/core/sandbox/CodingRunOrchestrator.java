package cn.agentflow.core.sandbox;

import cn.agentflow.api.enums.EventType;
import cn.agentflow.api.enums.RunStatus;
import cn.agentflow.api.enums.TaskStatus;
import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.entity.AfUsage;
import cn.agentflow.core.mapper.*;
import cn.agentflow.core.service.AgentFlowMetrics;
import cn.agentflow.core.service.EventPublisherService;
import cn.agentflow.core.service.RedisRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Full lifecycle orchestrator for a single distributed Agent Run:
 * Budget check (with HOL backoff) -> Generation-bound Redis Lua slot & sliding-window RPM ->
 * Deterministic CAS lease + Fencing Token -> Heartbeat renewal (with local deadline self-kill & slot TTL renewal) ->
 * Git Worktree -> Execution Engine + Turn-level budget & loop-guard circuit breakers ->
 * Guaranteed usage settlement (including aborted/circuit-broken runs) -> Git Diff -> WAITING_APPROVAL.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodingRunOrchestrator {

    private final AfRunMapper runMapper;
    private final AfScheduleTaskMapper taskMapper;
    private final AfProjectMapper projectMapper;
    private final AfAgentEventMapper eventMapper;
    private final AfUsageMapper usageMapper;
    private final RedisRateLimiter rateLimiter;
    private final GitWorktreeManager worktreeManager;
    private final AgentExecutionEngine executionEngine;
    private final ClaudeStreamJsonParser streamJsonParser;
    private final EventPublisherService eventPublisher;
    private final AgentFlowProperties properties;
    private final AgentFlowMetrics metrics;
    private final ObjectMapper objectMapper;

    public boolean executeRun(Long runId, String workerId, BooleanSupplier externalStopSignal) {
        AfRun run = runMapper.findById(runId);
        if (run == null || !RunStatus.READY.name().equals(run.getStatus())) {
            log.debug("[CodingOrchestrator] Skip runId={} (status={})", runId, run == null ? "NULL" : run.getStatus());
            return false;
        }

        AfScheduleTask task = taskMapper.findById(run.getTaskId());
        AfProject project = projectMapper.findById(run.getProjectId());
        if (task == null || project == null) {
            log.warn("[CodingOrchestrator] Missing task/project for runId={}", runId);
            return false;
        }

        // 1. Project daily token budget check (with 60s deferral so budget-exhausted projects never spin-block)
        long todayUsed = usageMapper.sumTodayTokensByProject(project.getId());
        if (todayUsed >= project.getDailyTokenLimit()) {
            log.warn("[CodingOrchestrator] Project {} daily token limit reached ({}/{}), deferring runId={} by 60s",
                project.getId(), todayUsed, project.getDailyTokenLimit(), runId);
            runMapper.deferReadyRun(runId, 60);
            eventPublisher.publish(project.getId(), task.getId(), runId, 0, EventType.ERROR,
                Map.of("message", "项目今日 Token 预算已耗尽 (" + todayUsed + "/" + project.getDailyTokenLimit() + ")，已延迟 60s 退避"));
            return false;
        }

        // Deterministic generation binding: we know the exact Fencing Token BEFORE claiming
        long expectedLeaseToken = run.getLeaseToken() == null ? 0L : run.getLeaseToken();
        final long leaseToken = expectedLeaseToken + 1L;
        final int attemptNo = (run.getAttemptNo() == null ? 0 : run.getAttemptNo()) + 1;

        // 2. Generation-bound Redis Lua concurrency slot FIRST (never burn RPM while queued),
        //    then true sliding-window RPM check.
        if (!rateLimiter.tryAcquireConcurrencySlot(project.getId(), runId, leaseToken, project.getMaxConcurrentRuns())) {
            return false;
        }
        if (!rateLimiter.tryAcquireRpm(project.getId())) {
            rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken);
            return false;
        }

        // 3. Atomic CAS lease acquisition bound strictly to (expectedVersion, expectedLeaseToken)
        int leaseSeconds = properties.getLease().getDurationSeconds();
        int claimed = runMapper.claimLeaseCas(runId, run.getVersion(), expectedLeaseToken, workerId, leaseSeconds);
        if (claimed != 1) {
            rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken);
            log.info("[CodingOrchestrator] CAS lease lost for runId={} expectedToken={} (another worker claimed it)",
                runId, expectedLeaseToken);
            return false;
        }

        long startMs = System.currentTimeMillis();
        final long leaseDurationNanos = TimeUnit.SECONDS.toNanos(leaseSeconds);
        final AtomicLong lastRenewSuccessNanos = new AtomicLong(System.nanoTime());
        metrics.recordClaimed();

        // Update Task status ONLY if this run is still current_run_id (or set if first time)
        taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.RUNNING.name());

        AtomicInteger seqCounter = new AtomicInteger(eventMapper.findMaxSeqByRunId(runId));
        AtomicBoolean leaseLost = new AtomicBoolean(false);
        AtomicReference<String> circuitBreakReason = new AtomicReference<>(null);
        AtomicLong streamingEffectiveTokens = new AtomicLong(0L);
        AtomicLong streamingRawInputTokens = new AtomicLong(0L);
        AtomicLong streamingRawOutputTokens = new AtomicLong(0L);
        AtomicBoolean finalUsageRecorded = new AtomicBoolean(false);
        AtomicReference<String> observedModel = new AtomicReference<>(properties.getClaude().getModel());
        Set<String> countedMessageIds = ConcurrentHashMap.newKeySet();
        AtomicInteger totalToolCalls = new AtomicInteger(0);
        AtomicInteger consecutiveToolErrors = new AtomicInteger(0);
        AtomicReference<String> finalSummaryRef = new AtomicReference<>("");

        eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(), EventType.STATUS,
            Map.of("status", RunStatus.RUNNING.name(), "workerId", workerId, "leaseToken", leaseToken, "attemptNo", attemptNo,
                "message", "Worker [" + workerId + "] 已抢占租约 (FencingToken=" + leaseToken + ")，准备隔离工作区..."));

        // 4. Heartbeat lease renewal daemon with monotonic local-deadline self-kill + Redis slot TTL renewal
        ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "af-lease-renew-" + runId + "-t" + leaseToken);
            t.setDaemon(true);
            return t;
        });
        int renewSec = Math.max(1, properties.getLease().getRenewIntervalSeconds());
        long safetyMarginNanos = TimeUnit.SECONDS.toNanos(Math.max(1, Math.min(3, renewSec / 2)));
        heartbeat.scheduleAtFixedRate(() -> {
            try {
                int updated = runMapper.renewLease(runId, leaseToken, leaseSeconds);
                if (updated == 1) {
                    lastRenewSuccessNanos.set(System.nanoTime());
                    rateLimiter.renewConcurrencySlot(project.getId(), runId, leaseToken);
                } else {
                    log.warn("[CodingOrchestrator] Lost lease during heartbeat! runId={} leaseToken={}", runId, leaseToken);
                    leaseLost.set(true);
                    executionEngine.stopRun(runId);
                }
            } catch (Exception e) {
                long elapsed = System.nanoTime() - lastRenewSuccessNanos.get();
                log.warn("[CodingOrchestrator] Heartbeat DB error runId={} leaseToken={} (elapsedSinceLastOk={}ms): {}",
                    runId, leaseToken, TimeUnit.NANOSECONDS.toMillis(elapsed), e.getMessage());
                if (elapsed >= Math.max(TimeUnit.SECONDS.toNanos(1), leaseDurationNanos - safetyMarginNanos)) {
                    log.error("[CodingOrchestrator] Local lease deadline reached during DB outage! Self-terminating runId={} leaseToken={}",
                        runId, leaseToken);
                    leaseLost.set(true);
                    executionEngine.stopRun(runId);
                }
            }
        }, renewSec, renewSec, TimeUnit.SECONDS);

        try {
            // 5. Prepare isolated Git Worktree & branch
            GitWorktreeManager.WorktreeInfo wt = worktreeManager.prepareWorktree(
                project, task.getId(), runId, run.getBranchName());
            runMapper.updateRuntimeContext(runId, leaseToken, wt.getBranchName(), wt.getWorktreePath().toString(), null);

            String mode = executionEngine.resolveMode(project.getSandboxImage());
            eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(), EventType.SYSTEM,
                Map.of("branch", wt.getBranchName(), "mode", mode,
                    "message", "已创建隔离 Git Worktree 分支 `" + wt.getBranchName() + "`，启动执行引擎 [" + mode + "]"));

            // 6. Build prompt (append HITL review feedback if rejected previously)
            String prompt = buildPrompt(task, run, wt.getBranchName());

            BooleanSupplier stopCheck = () -> {
                if (externalStopSignal.getAsBoolean() || leaseLost.get() || circuitBreakReason.get() != null) {
                    return true;
                }
                AfRun latest = runMapper.findById(runId);
                return latest == null
                    || RunStatus.CANCELLED.name().equals(latest.getStatus())
                    || !Long.valueOf(leaseToken).equals(latest.getLeaseToken());
            };

            AgentExecutionEngine.ExecutionRequest execReq = AgentExecutionEngine.ExecutionRequest.builder()
                .runId(runId)
                .taskId(task.getId())
                .taskTitle(task.getTitle())
                .leaseToken(leaseToken)
                .worktreePath(wt.getWorktreePath())
                .sandboxImage(project.getSandboxImage())
                .prompt(prompt)
                .resumeSessionId(run.getClaudeSessionId())
                .build();

            int maxToolCalls = properties.getGuard().getMaxToolCalls();
            int maxConsecErr = properties.getGuard().getMaxConsecutiveToolErrors();

            // 7. Stream execution with MID-FLIGHT Turn-level Token Budget & Tool Loop Guard
            AgentExecutionEngine.ExecutionOutcome outcome = executionEngine.execute(
                execReq,
                containerName -> runMapper.updateRuntimeContext(
                    runId, leaseToken, wt.getBranchName(), wt.getWorktreePath().toString(), containerName),
                rawLine -> {
                    ClaudeStreamJsonParser.ParsedLine parsed = streamJsonParser.parseLine(rawLine);
                    if (parsed.getModel() != null && !parsed.getModel().isBlank()) {
                        observedModel.set(parsed.getModel());
                    }
                    if (parsed.getSessionId() != null && !parsed.getSessionId().isBlank()) {
                        runMapper.updateSessionIdWithFence(runId, leaseToken, parsed.getSessionId());
                    }
                    if (parsed.getEvents() != null) {
                        for (ClaudeStreamJsonParser.StructuredEvent ev : parsed.getEvents()) {
                            eventPublisher.publish(project.getId(), task.getId(), runId,
                                seqCounter.incrementAndGet(), ev.getType(), ev.getPayload());
                        }
                    }

                    // Mid-flight Turn-level Effective Token Budget Circuit Breaker (deduplicated per message.id)
                    if (parsed.isAssistantTurn() && (parsed.getEffectiveBudgetTokens() > 0 || parsed.getInputTokens() > 0 || parsed.getOutputTokens() > 0)) {
                        boolean firstForMsg = parsed.getMessageId() == null || countedMessageIds.add(parsed.getMessageId());
                        if (firstForMsg) {
                            streamingRawInputTokens.addAndGet(Math.max(0L, parsed.getInputTokens()));
                            streamingRawOutputTokens.addAndGet(Math.max(0L, parsed.getOutputTokens()));
                            long acc = streamingEffectiveTokens.addAndGet(Math.max(0L, parsed.getEffectiveBudgetTokens()));
                            if (task.getMaxBudgetTokens() != null && acc > task.getMaxBudgetTokens()) {
                                String reason = "执行中实时触发单任务等效 Token 预算熔断 (" + acc + "/" + task.getMaxBudgetTokens() + ")，已立即强杀止损";
                                if (circuitBreakReason.compareAndSet(null, reason)) {
                                    metrics.recordCircuitBroken();
                                    eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                                        EventType.ERROR, Map.of("message", reason));
                                    executionEngine.stopRun(runId);
                                }
                            }
                        }
                    }

                    // Mid-flight Tool Call Loop Guard
                    if (parsed.getToolUseCount() > 0) {
                        int calls = totalToolCalls.addAndGet(parsed.getToolUseCount());
                        if (calls > maxToolCalls) {
                            String reason = "触发死循环熔断：工具调用总次数超过上限 (" + calls + "/" + maxToolCalls + ")";
                            if (circuitBreakReason.compareAndSet(null, reason)) {
                                metrics.recordCircuitBroken();
                                eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                                    EventType.ERROR, Map.of("message", reason));
                                executionEngine.stopRun(runId);
                            }
                        }
                    }
                    if (parsed.getToolErrorCount() > 0) {
                        int errs = consecutiveToolErrors.addAndGet(parsed.getToolErrorCount());
                        if (errs >= maxConsecErr) {
                            String reason = "触发死循环熔断：连续工具报错达到 " + errs + " 次";
                            if (circuitBreakReason.compareAndSet(null, reason)) {
                                metrics.recordCircuitBroken();
                                eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                                    EventType.ERROR, Map.of("message", reason));
                                executionEngine.stopRun(runId);
                            }
                        }
                    } else if (parsed.getToolSuccessCount() > 0) {
                        consecutiveToolErrors.set(0);
                    }

                    if (parsed.isFinalResult()) {
                        if (parsed.getResultText() != null && !parsed.getResultText().isBlank()) {
                            finalSummaryRef.set(parsed.getResultText());
                        }
                        if (parsed.getInputTokens() > 0 || parsed.getOutputTokens() > 0) {
                            usageMapper.insertIgnore(AfUsage.builder()
                                .requestId("run-" + runId + "-att-" + attemptNo + "-final")
                                .projectId(project.getId())
                                .taskId(task.getId())
                                .runId(runId)
                                .model(observedModel.get())
                                .inputTokens(parsed.getInputTokens())
                                .outputTokens(parsed.getOutputTokens())
                                .costUsd(parsed.getCostUsd() != null ? parsed.getCostUsd() : BigDecimal.ZERO)
                                .build());
                            finalUsageRecorded.set(true);
                        }
                    }
                },
                stopCheck
            );

            // Settle streaming token usage even if process was killed mid-flight (budget circuit-break / cancel / crash)
            settleFallbackUsageIfNeeded(finalUsageRecorded, project.getId(), task.getId(), runId, attemptNo,
                observedModel.get(), streamingRawInputTokens.get(), streamingRawOutputTokens.get());

            if (leaseLost.get()) {
                log.warn("[CodingOrchestrator] Aborting writeback due to lost Fencing Token runId={} leaseToken={}", runId, leaseToken);
                return false;
            }

            if (circuitBreakReason.get() != null) {
                int updated = runMapper.completeWithFence(runId, leaseToken, RunStatus.FAILED.name(),
                    null, null, circuitBreakReason.get());
                if (updated == 1) {
                    taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.FAILED.name());
                    eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                        EventType.STATUS, Map.of("status", TaskStatus.FAILED.name(), "message", circuitBreakReason.get()));
                }
                return true;
            }

            if (outcome.isCancelled() || stopCheck.getAsBoolean()) {
                int updated = runMapper.completeWithFence(runId, leaseToken, RunStatus.CANCELLED.name(),
                    null, null, outcome.getErrorMessage() != null ? outcome.getErrorMessage() : "任务被取消");
                if (updated == 1) {
                    taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.CANCELLED.name());
                    eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                        EventType.STATUS, Map.of("status", TaskStatus.CANCELLED.name(), "message", "执行已终止"));
                }
                return true;
            }

            if (outcome.getExitCode() != 0) {
                String err = outcome.getErrorMessage() != null ? outcome.getErrorMessage() : "Agent 执行失败";
                int updated = runMapper.completeWithFence(runId, leaseToken, RunStatus.FAILED.name(), null, null, err);
                if (updated == 1) {
                    taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.FAILED.name());
                    eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                        EventType.ERROR, Map.of("status", TaskStatus.FAILED.name(), "message", err));
                }
                return true;
            }

            // 8. Auto-commit any uncommitted edits on isolated branch & extract Git Diff for HITL review
            worktreeManager.commitAllChangesIfAny(wt.getWorktreePath(),
                "feat(agentflow): task #" + task.getId() + " - " + task.getTitle());
            GitWorktreeManager.DiffResult diff = worktreeManager.extractDiff(
                Path.of(project.getRepoPath()), project.getDefaultBranch(), wt.getBranchName());
            String diffSummaryJson = objectMapper.writeValueAsString(Map.of(
                "files", diff.getFiles(),
                "totalAdditions", diff.getTotalAdditions(),
                "totalDeletions", diff.getTotalDeletions()
            ));

            String summary = finalSummaryRef.get().isBlank()
                ? "Agent 已完成分支 " + wt.getBranchName() + " 的开发（+" + diff.getTotalAdditions() + "/-" + diff.getTotalDeletions() + "），等待人工审查合并。"
                : finalSummaryRef.get();

            int updated = runMapper.completeWithFence(runId, leaseToken, RunStatus.WAITING_APPROVAL.name(),
                diffSummaryJson, diff.getDiffContent(), summary);
            if (updated == 1) {
                taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.WAITING_APPROVAL.name());
                eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                    EventType.DIFF_READY, Map.of(
                        "status", TaskStatus.WAITING_APPROVAL.name(),
                        "branch", wt.getBranchName(),
                        "filesCount", diff.getFiles().size(),
                        "additions", diff.getTotalAdditions(),
                        "deletions", diff.getTotalDeletions(),
                        "message", "代码改动已就绪，请审阅 Git Diff 并审批合并"
                    ));
            }
            return true;
        } catch (Exception e) {
            log.error("[CodingOrchestrator] Unhandled failure for runId={}: {}", runId, e.getMessage(), e);
            settleFallbackUsageIfNeeded(finalUsageRecorded, project.getId(), task.getId(), runId, attemptNo,
                observedModel.get(), streamingRawInputTokens.get(), streamingRawOutputTokens.get());
            int updated = runMapper.completeWithFence(runId, leaseToken, RunStatus.FAILED.name(),
                null, null, "执行异常: " + e.getMessage());
            if (updated == 1) {
                taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.FAILED.name());
                eventPublisher.publish(project.getId(), task.getId(), runId, seqCounter.incrementAndGet(),
                    EventType.ERROR, Map.of("status", TaskStatus.FAILED.name(), "message", "执行异常: " + e.getMessage()));
            }
            return true;
        } finally {
            heartbeat.shutdownNow();
            // Releases ONLY this exact generation's concurrency slot (never removes a newer attempt's slot)
            rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken);
            metrics.recordFinished(System.currentTimeMillis() - startMs);
            try {
                if (!runMapper.findReadyRunIds(1).isEmpty()) {
                    eventPublisher.publishDispatchSignal(0L);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void settleFallbackUsageIfNeeded(AtomicBoolean finalUsageRecorded,
                                             Long projectId, Long taskId, Long runId, int attemptNo,
                                             String model, long inputTokens, long outputTokens) {
        if (finalUsageRecorded.compareAndSet(false, true) && (inputTokens > 0 || outputTokens > 0)) {
            usageMapper.insertIgnore(AfUsage.builder()
                .requestId("run-" + runId + "-att-" + attemptNo + "-partial")
                .projectId(projectId)
                .taskId(taskId)
                .runId(runId)
                .model(model != null ? model : properties.getClaude().getModel())
                .inputTokens(inputTokens)
                .outputTokens(outputTokens)
                .costUsd(BigDecimal.ZERO)
                .build());
        }
    }

    private String buildPrompt(AfScheduleTask task, AfRun run, String branchName) {
        if (run.getReviewComment() != null && !run.getReviewComment().isBlank()) {
            return "人工代码审查被打回，请基于当前分支已有修改继续修正以下评审意见，并在修改完成后运行测试验证：\n"
                + "【评审意见】" + run.getReviewComment() + "\n\n"
                + "【原始任务目标】" + task.getPrompt();
        }
        return "你正在实验室项目隔离分支 `" + branchName + "` 中工作。\n"
            + "请完成以下开发任务，编写清晰的单元测试并运行验证通过，最后给出简洁的改动总结（无需推送到远程，改动留在本地分支即可）：\n\n"
            + task.getPrompt();
    }
}
