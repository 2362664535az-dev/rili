package cn.agentflow.core.service;

import cn.agentflow.api.enums.ApprovalDecision;
import cn.agentflow.api.enums.EventType;
import cn.agentflow.api.enums.RunStatus;
import cn.agentflow.api.enums.TaskStatus;
import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfApprovalLog;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.AfApprovalLogMapper;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.sandbox.GitWorktreeManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Control-plane reconciliation loop executed by Disjob {@code agentflow-control} workers:
 * 1) Activates due scheduled tasks whose DAG dependencies are satisfied & signals instant Disjob dispatch;
 * 2) Reclaims expired leases with CAS-BEFORE-CLEANUP ordering, generation-scoped orphan container GC,
 *    and Poison Pill protection (max_attempts dead-letter + exponential backoff);
 * 3) Recovers runs stuck in MERGING state after a server crash between Git merge and DB writeback.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconciliationService {

    private final AfScheduleTaskMapper taskMapper;
    private final AfRunMapper runMapper;
    private final AfProjectMapper projectMapper;
    private final AfApprovalLogMapper approvalLogMapper;
    private final DagValidator dagValidator;
    private final AgentExecutionEngine executionEngine;
    private final GitWorktreeManager worktreeManager;
    private final RedisRateLimiter rateLimiter;
    private final EventPublisherService eventPublisher;
    private final AgentFlowProperties properties;
    private final AgentFlowMetrics metrics;
    private final TransactionTemplate transactionTemplate;

    public Map<String, Integer> reconcileOnce(int batchSize) {
        int triggered = activateDueTasks(batchSize);
        int reclaimed = reclaimExpiredLeases(batchSize);
        int recoveredMerges = reconcileStuckMergingRuns(batchSize);
        return Map.of("triggered", triggered, "reclaimed", reclaimed, "recoveredMerges", recoveredMerges);
    }

    public int activateDueTasks(int batchSize) {
        if (batchSize <= 0) {
            return 0;
        }
        Map<Long, Set<Long>> satisfiedDependenciesByProject = new HashMap<>();
        int triggeredCount = 0;
        List<AfScheduleTask> dueTasks = taskMapper.findDueTasks(batchSize);

        // A blocked dependency must not consume an activation slot. Scan onward using a stable
        // keyset cursor: OFFSET would skip rows when earlier tasks leave the due-state query.
        while (!dueTasks.isEmpty()) {
            for (AfScheduleTask task : dueTasks) {
                List<Long> dependencyIds = dagValidator.parseDependsOn(task.getDependsOnJson());
                boolean depsReady = dependencyIds.isEmpty() || satisfiedDependenciesByProject
                    .computeIfAbsent(task.getProjectId(), taskMapper::findSatisfiedDependencyIds)
                    .containsAll(dependencyIds);
                if (!depsReady) {
                    if (TaskStatus.SCHEDULED.name().equals(task.getStatus())) {
                        int updated = taskMapper.markPendingDependencies(task.getId(), task.getVersion());
                        if (updated == 1) {
                            eventPublisher.publish(task.getProjectId(), task.getId(), null, 0, EventType.TASK_UPDATED,
                                Map.of("status", TaskStatus.PENDING_DEPS.name(), "message", "已到预约时间，等待前置依赖任务审批合并完成"));
                        }
                    }
                    continue;
                }

                if (activateDueCandidate(task)) {
                    triggeredCount++;
                    if (triggeredCount >= batchSize) {
                        return triggeredCount;
                    }
                }
            }

            if (dueTasks.size() < batchSize) {
                break;
            }
            AfScheduleTask last = dueTasks.get(dueTasks.size() - 1);
            dueTasks = taskMapper.findDueTasksAfter(last.getScheduledAt(), last.getId(), batchSize);
        }
        return triggeredCount;
    }

    private boolean activateDueCandidate(AfScheduleTask candidate) {
        return Boolean.TRUE.equals(transactionTemplate.execute(transaction -> {
            // Share the project lock with manual launch, schedule edits and deletion.
            if (projectMapper.lockByIdForUpdate(candidate.getProjectId()) == null) {
                return false;
            }
            AfScheduleTask task = taskMapper.findDueTaskById(candidate.getId());
            if (task == null || runMapper.countActiveRunsByTaskId(task.getId()) > 0) {
                return false;
            }
            if (!areDependenciesSatisfied(task)) {
                return false;
            }
            String idempotencyKey = "CRON".equalsIgnoreCase(task.getScheduleType())
                ? "task-" + task.getId() + "-cron-" + task.getScheduledAt()
                : "task-" + task.getId() + "-initial";
            return enqueueRunForTask(task, idempotencyKey, null, null, null) != null;
        }));
    }

    boolean areDependenciesSatisfied(AfScheduleTask task) {
        List<Long> dependencyIds = dagValidator.parseDependsOn(task.getDependsOnJson());
        return dependencyIds.isEmpty()
            || taskMapper.findSatisfiedDependencyIds(task.getProjectId()).containsAll(dependencyIds);
    }

    /**
     * Idempotently enqueues a READY AfRun and broadcasts an event-driven Disjob dispatch signal.
     */
    public AfRun enqueueRunForTask(AfScheduleTask task,
                                   String idempotencyKey,
                                   String existingBranch,
                                   String resumeSessionId,
                                   String reviewComment) {
        AfRun newRun = AfRun.builder()
            .taskId(task.getId())
            .projectId(task.getProjectId())
            .idempotencyKey(idempotencyKey)
            .maxAttempts(3)
            .status(RunStatus.READY.name())
            .branchName(existingBranch)
            .claudeSessionId(resumeSessionId)
            .reviewComment(reviewComment)
            .build();
        runMapper.insertIgnore(newRun);
        AfRun persisted = runMapper.findByIdempotencyKey(idempotencyKey);
        if (persisted == null) {
            return null;
        }
        taskMapper.updateStatusAndRunId(task.getId(), TaskStatus.QUEUED.name(), persisted.getId());
        eventPublisher.publish(task.getProjectId(), task.getId(), persisted.getId(), 0, EventType.STATUS,
            Map.of("status", TaskStatus.QUEUED.name(), "runId", persisted.getId(),
                "message", "任务已触发并入队，正在事件驱动 Disjob 立即分片派发至 coding-worker"));
        eventPublisher.publishDispatchSignal(persisted.getId());
        return persisted;
    }

    /**
     * Reclaims RUNNING runs whose lease has expired with strict CAS-BEFORE-CLEANUP safety:
     * 1) Atomically transition DB state first (guarded by expected lease_token AND lease_until < NOW());
     * 2) ONLY when CAS wins (updated == 1), clean up orphan containers matching BOTH run_id AND expired lease_token,
     *    and release the generation-bound Redis concurrency slot.
     * This guarantees a controller racing with a successful renewal or a newly started attempt NEVER kills live work.
     */
    public int reclaimExpiredLeases(int batchSize) {
        List<AfRun> expired = runMapper.findExpiredRunningRuns(batchSize);
        int reclaimedCount = 0;
        for (AfRun run : expired) {
            long expiredToken = run.getLeaseToken() == null ? 0L : run.getLeaseToken();
            int maxAttempts = run.getMaxAttempts() == null ? 3 : run.getMaxAttempts();
            int attempts = run.getAttemptNo() == null ? 1 : run.getAttemptNo();

            log.warn("[Reconciliation] Evaluating expired lease runId={} owner={} attempt={}/{} leaseToken={}",
                run.getId(), run.getLeaseOwner(), attempts, maxAttempts, expiredToken);

            if (attempts >= maxAttempts) {
                String reason = "毒丸任务熔断：连续 " + attempts + "/" + maxAttempts + " 次执行期间 Worker 失联/异常，已转入死信 FAILED 防止拖垮集群";
                int dl = runMapper.markDeadLetterExpiredLease(run.getId(), expiredToken, reason);
                if (dl != 1) {
                    log.info("[Reconciliation] Dead-letter CAS skipped (renewed or already reclaimed): runId={} token={}",
                        run.getId(), expiredToken);
                    continue;
                }
                cleanupExpiredGenerationResources(run, expiredToken);
                reclaimedCount++;
                metrics.recordDeadLetter();
                taskMapper.updateStatusIfCurrentRun(run.getTaskId(), run.getId(), TaskStatus.FAILED.name());
                eventPublisher.publish(run.getProjectId(), run.getTaskId(), run.getId(), 0, EventType.ERROR,
                    Map.of("status", TaskStatus.FAILED.name(), "deadLetter", true, "message", reason));
                continue;
            }

            int baseSec = properties.getGuard().getRetryBaseBackoffSeconds();
            int backoffSec = (int) Math.min(300, baseSec * Math.pow(3, Math.max(0, attempts - 1)));
            if (attempts <= 1) {
                backoffSec = 2;
            }

            int updated = runMapper.reclaimExpiredLeaseWithBackoff(run.getId(), expiredToken, backoffSec);
            if (updated != 1) {
                log.info("[Reconciliation] Reclaim CAS skipped (renewed or already reclaimed): runId={} token={}",
                    run.getId(), expiredToken);
                continue;
            }

            int gcContainers = cleanupExpiredGenerationResources(run, expiredToken);
            reclaimedCount++;
            metrics.recordLeaseReclaimed();
            taskMapper.updateStatusIfCurrentRun(run.getTaskId(), run.getId(), TaskStatus.QUEUED.name());
            eventPublisher.publish(run.getProjectId(), run.getTaskId(), run.getId(), 0, EventType.SYSTEM,
                Map.of(
                    "status", TaskStatus.QUEUED.name(),
                    "orphanContainersKilled", gcContainers,
                    "expiredLeaseToken", expiredToken,
                    "backoffSeconds", backoffSec,
                    "message", "检测到 Worker 失联，CAS 回收成功并清理旧代际孤儿容器(" + gcContainers + ")，按退避策略 " + backoffSec + "s 后重新派发续跑"
                ));
            if (backoffSec <= 2) {
                eventPublisher.publishDispatchSignal(run.getId());
            }
        }
        return reclaimedCount;
    }

    /**
     * Crash recovery for runs stuck in MERGING state (e.g. server crashed right after git merge before DB update).
     * Uses `git merge-base --is-ancestor` as the idempotent ground truth:
     * - If branch is already merged into defaultBranch -> finalize DB as SUCCEEDED;
     * - Otherwise -> safely revert MERGING -> WAITING_APPROVAL so reviewer can retry.
     */
    public int reconcileStuckMergingRuns(int batchSize) {
        List<AfRun> stuck = runMapper.findStuckMergingRuns(90, batchSize);
        int recovered = 0;
        for (AfRun run : stuck) {
            AfProject project = projectMapper.findById(run.getProjectId());
            if (project == null || run.getBranchName() == null || run.getBranchName().isBlank()) {
                continue;
            }
            Path repoPath = Path.of(project.getRepoPath());
            String baseBranch = project.getDefaultBranch();
            boolean merged = worktreeManager.isBranchMergedInto(repoPath, baseBranch, run.getBranchName());
            if (merged) {
                String sha = worktreeManager.resolveBranchHeadSha(repoPath, baseBranch);
                Boolean finalized = transactionTemplate.execute(status -> {
                    int cas = runMapper.casUpdateApprovalState(
                        run.getId(), RunStatus.MERGING.name(), RunStatus.SUCCEEDED.name(),
                        run.getReviewerId(), run.getReviewComment());
                    if (cas != 1) return false;

                    taskMapper.updateStatusIfCurrentRun(run.getTaskId(), run.getId(), TaskStatus.SUCCEEDED.name());
                    approvalLogMapper.insert(AfApprovalLog.builder()
                        .taskId(run.getTaskId())
                        .runId(run.getId())
                        .reviewerId(run.getReviewerId() == null ? 0L : run.getReviewerId())
                        .decision(ApprovalDecision.APPROVED.name())
                        .comment("崩溃恢复对账补全：检测到分支已合并至 " + baseBranch)
                        .mergeCommitSha(sha)
                        .build());
                    AfScheduleTask task = taskMapper.findById(run.getTaskId());
                    String nextFire = CronTaskRescheduler.advanceNextOccurrence(taskMapper, task, run.getId());
                    eventPublisher.publish(run.getProjectId(), run.getTaskId(), run.getId(), 0, EventType.STATUS,
                        Map.of("status", TaskStatus.SUCCEEDED.name(), "mergeCommitSha", sha,
                            "message", "对账巡检检测到分支已完成合并，已自动补全数据库终态为 SUCCEEDED"
                                + (nextFire != null ? "，周期任务已自动排至下一周期 " + nextFire : "")));
                    return true;
                });
                if (Boolean.TRUE.equals(finalized)) {
                    worktreeManager.removeWorktree(repoPath, run.getWorktreePath());
                    recovered++;
                }
            } else {
                int cas = runMapper.casUpdateApprovalState(
                    run.getId(), RunStatus.MERGING.name(), RunStatus.WAITING_APPROVAL.name(),
                    run.getReviewerId(), "合并过程异常中断，对账巡检已回退为待审批");
                if (cas == 1) {
                    eventPublisher.publish(run.getProjectId(), run.getTaskId(), run.getId(), 0, EventType.SYSTEM,
                        Map.of("status", RunStatus.WAITING_APPROVAL.name(),
                            "message", "检测到 MERGING 超时且分支未合入主干，已安全回退为 WAITING_APPROVAL"));
                    recovered++;
                }
            }
        }
        return recovered;
    }

    private int cleanupExpiredGenerationResources(AfRun run, long expiredToken) {
        int gcContainers = executionEngine.reclaimOrphanContainers(run.getId(), expiredToken);
        if (run.getContainerId() != null && run.getContainerId().endsWith("-t" + expiredToken)) {
            executionEngine.killContainer(run.getContainerId());
        }
        rateLimiter.releaseConcurrencySlot(run.getProjectId(), run.getId(), expiredToken);
        return gcContainers;
    }
}
