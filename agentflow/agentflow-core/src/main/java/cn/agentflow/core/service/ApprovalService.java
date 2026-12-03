package cn.agentflow.core.service;

import cn.agentflow.api.dto.ApprovalRequest;
import cn.agentflow.api.dto.DiffResponse;
import cn.agentflow.api.enums.ApprovalDecision;
import cn.agentflow.api.enums.EventType;
import cn.agentflow.api.enums.RunStatus;
import cn.agentflow.api.enums.TaskStatus;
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
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Handles HITL code review approval (merge branch + atomic DB finalization + unlock downstream DAG tasks
 * + Cron next-fire reschedule), rejection with review feedback (--resume on the same branch),
 * and strictly guarded cross-process run cancellation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final AfRunMapper runMapper;
    private final AfScheduleTaskMapper taskMapper;
    private final AfProjectMapper projectMapper;
    private final AfApprovalLogMapper approvalLogMapper;
    private final GitWorktreeManager worktreeManager;
    private final AgentExecutionEngine executionEngine;
    private final ReconciliationService reconciliationService;
    private final EventPublisherService eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public DiffResponse getRunDiff(Long runId) {
        AfRun run = runMapper.findById(runId);
        if (run == null) {
            throw new IllegalArgumentException("Run 不存在: runId=" + runId);
        }
        List<DiffResponse.FileChangeStat> files = Collections.emptyList();
        int totalAdd = 0;
        int totalDel = 0;
        if (run.getDiffSummaryJson() != null && !run.getDiffSummaryJson().isBlank()) {
            try {
                Map<String, Object> map = objectMapper.readValue(run.getDiffSummaryJson(), new TypeReference<>() {});
                files = objectMapper.convertValue(map.getOrDefault("files", Collections.emptyList()),
                    new TypeReference<List<DiffResponse.FileChangeStat>>() {});
                totalAdd = ((Number) map.getOrDefault("totalAdditions", 0)).intValue();
                totalDel = ((Number) map.getOrDefault("totalDeletions", 0)).intValue();
            } catch (Exception ignored) {
            }
        }
        return DiffResponse.builder()
            .runId(run.getId())
            .taskId(run.getTaskId())
            .branchName(run.getBranchName())
            .status(run.getStatus())
            .summaryOutput(run.getSummaryOutput())
            .diffContent(run.getDiffContent() == null ? "" : run.getDiffContent())
            .files(files)
            .totalAdditions(totalAdd)
            .totalDeletions(totalDel)
            .build();
    }

    public Map<String, Object> approveAndMerge(Long runId, ApprovalRequest req) {
        AfRun run = runMapper.findById(runId);
        if (run == null) {
            throw new IllegalArgumentException("Run 不存在: runId=" + runId);
        }
        int locked = runMapper.casUpdateApprovalState(
            runId, RunStatus.WAITING_APPROVAL.name(), RunStatus.MERGING.name(),
            req.getReviewerId(), req.getComment());
        if (locked != 1) {
            throw new IllegalStateException("当前 Run 状态不是 WAITING_APPROVAL，无法审批合并 (status=" + run.getStatus() + ")");
        }

        AfProject project = projectMapper.findById(run.getProjectId());
        AfScheduleTask task = taskMapper.findById(run.getTaskId());
        String commitSha;
        try {
            commitSha = worktreeManager.mergeBranch(
                Path.of(project.getRepoPath()),
                project.getDefaultBranch(),
                run.getBranchName(),
                "merge(agentflow): approve task #" + task.getId() + " - " + task.getTitle()
            );
            worktreeManager.removeWorktree(Path.of(project.getRepoPath()), run.getWorktreePath());
        } catch (Exception e) {
            runMapper.casUpdateApprovalState(runId, RunStatus.MERGING.name(), RunStatus.WAITING_APPROVAL.name(),
                req.getReviewerId(), e.getMessage());
            throw new IllegalStateException(e.getMessage(), e);
        }

        // Group all post-merge DB writes (Run -> SUCCEEDED, Task -> SUCCEEDED, ApprovalLog, CRON advance, Event)
        // inside a single programmatic transaction so DB state never ends up half-updated.
        String nextCronTime = transactionTemplate.execute(status -> {
            runMapper.casUpdateApprovalState(runId, RunStatus.MERGING.name(), RunStatus.SUCCEEDED.name(),
                req.getReviewerId(), req.getComment());
            taskMapper.updateStatusIfCurrentRun(task.getId(), runId, TaskStatus.SUCCEEDED.name());

            approvalLogMapper.insert(AfApprovalLog.builder()
                .taskId(task.getId())
                .runId(runId)
                .reviewerId(req.getReviewerId())
                .decision(ApprovalDecision.APPROVED.name())
                .comment(req.getComment())
                .mergeCommitSha(commitSha)
                .build());

            String nextFire = CronTaskRescheduler.advanceNextOccurrence(taskMapper, task, runId);

            String shortSha = commitSha.length() >= 7 ? commitSha.substring(0, 7) : commitSha;
            eventPublisher.publish(project.getId(), task.getId(), runId, 0, EventType.STATUS,
                Map.of("status", TaskStatus.SUCCEEDED.name(), "mergeCommitSha", commitSha,
                    "message", "人工代码审查通过！分支 `" + run.getBranchName() + "` 已合并至 `" + project.getDefaultBranch() + "` (" + shortSha + ")"
                        + (nextFire != null ? "，周期任务已自动排至下一周期 " + nextFire : "")));
            return nextFire;
        });

        int unlocked = reconciliationService.activateDueTasks(20);
        return Map.of(
            "runId", runId,
            "taskId", task.getId(),
            "status", TaskStatus.SUCCEEDED.name(),
            "mergeCommitSha", commitSha,
            "unlockedDownstreamTasks", unlocked,
            "nextCronScheduledAt", nextCronTime == null ? "" : nextCronTime
        );
    }

    public AfRun rejectAndRequeue(Long runId, ApprovalRequest req) {
        AfRun run = runMapper.findById(runId);
        if (run == null) {
            throw new IllegalArgumentException("Run 不存在: runId=" + runId);
        }
        int updated = runMapper.casUpdateApprovalState(
            runId, RunStatus.WAITING_APPROVAL.name(), RunStatus.CHANGES_REQUESTED.name(),
            req.getReviewerId(), req.getComment());
        if (updated != 1) {
            throw new IllegalStateException("当前 Run 状态不是 WAITING_APPROVAL，无法打回 (status=" + run.getStatus() + ")");
        }

        approvalLogMapper.insert(AfApprovalLog.builder()
            .taskId(run.getTaskId())
            .runId(runId)
            .reviewerId(req.getReviewerId())
            .decision(ApprovalDecision.REJECTED.name())
            .comment(req.getComment())
            .build());

        AfScheduleTask task = taskMapper.findById(run.getTaskId());
        String key = "task-" + task.getId() + "-resume-" + UUID.randomUUID().toString().substring(0, 8);
        AfRun nextRun = reconciliationService.enqueueRunForTask(
            task, key, run.getBranchName(), run.getClaudeSessionId(), req.getComment());

        eventPublisher.publish(run.getProjectId(), run.getTaskId(), nextRun.getId(), 0, EventType.STATUS,
            Map.of("status", TaskStatus.QUEUED.name(), "previousRunId", runId, "newRunId", nextRun.getId(),
                "message", "审批打回修改（意见: " + (req.getComment() == null ? "无" : req.getComment()) + "），已携带 session_id 原分支续跑"));
        return nextRun;
    }

    /**
     * Cross-process cancellation guarded by state transition check:
     * refuses to cancel terminal historical runs (SUCCEEDED/FAILED/MERGING/CANCELLED) so Task state is never corrupted.
     */
    public void cancelRun(Long runId) {
        AfRun run = runMapper.findById(runId);
        if (run == null) {
            throw new IllegalArgumentException("Run 不存在: runId=" + runId);
        }
        int affected = runMapper.cancelRun(runId);
        if (affected != 1) {
            throw new IllegalStateException("当前 Run 已处于终态或正在合并，无法取消 (runId=" + runId + ", status=" + run.getStatus() + ")");
        }
        taskMapper.updateStatusIfCurrentRun(run.getTaskId(), runId, TaskStatus.CANCELLED.name());
        executionEngine.stopRun(runId);
        eventPublisher.publishKillSignal(runId, run.getContainerId());
        eventPublisher.publish(run.getProjectId(), run.getTaskId(), runId, 0, EventType.STATUS,
            Map.of("status", TaskStatus.CANCELLED.name(), "message", "成员主动取消任务，已跨节点广播强杀信令终止容器/进程"));
    }
}
