package cn.agentflow.core.service;

import cn.agentflow.api.dto.CreateTaskRequest;
import cn.agentflow.api.dto.UpdateTaskRequest;
import cn.agentflow.api.enums.EventType;
import cn.agentflow.api.enums.TaskStatus;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ScheduleTaskService {

    private final AfProjectMapper projectMapper;
    private final AfScheduleTaskMapper taskMapper;
    private final AfRunMapper runMapper;
    private final DagValidator dagValidator;
    private final ReconciliationService reconciliationService;
    private final EventPublisherService eventPublisher;

    public List<AfScheduleTask> listTasks(Long projectId, LocalDateTime from, LocalDateTime to) {
        if (from != null && to != null) {
            return taskMapper.findByProjectIdAndRange(projectId, from, to);
        }
        return taskMapper.findByProjectId(projectId);
    }

    @Transactional
    public AfScheduleTask createTask(Long projectId, CreateTaskRequest req) {
        // Lock the project row FOR UPDATE to serialize DAG topology validation and prevent write-skew cycles
        AfProject project = projectMapper.lockByIdForUpdate(projectId);
        if (project == null) {
            throw new IllegalArgumentException("项目不存在: projectId=" + projectId);
        }
        validateScheduleWindow(req.getScheduledAt(), req.getEndAt());
        String scheduleType = normalizeScheduleType(req.getScheduleType());
        String cronExpr = validateCronExpression(scheduleType, req.getCronExpr());

        List<AfScheduleTask> existing = taskMapper.findByProjectId(projectId);
        dagValidator.validateNoCycle(existing, null, req.getDependsOnTaskIds());

        AfScheduleTask task = AfScheduleTask.builder()
            .projectId(projectId)
            .creatorId(req.getCreatorId())
            .title(req.getTitle().trim())
            .prompt(req.getPrompt().trim())
            .scheduleType(scheduleType)
            .cronExpr(cronExpr)
            .scheduledAt(req.getScheduledAt())
            .endAt(req.getEndAt())
            .dependsOnJson(dagValidator.toJson(req.getDependsOnTaskIds()))
            .status(TaskStatus.SCHEDULED.name())
            .maxBudgetTokens(req.getMaxBudgetTokens() != null ? req.getMaxBudgetTokens() : 200000L)
            .version(0)
            .build();
        taskMapper.insert(task);
        AfScheduleTask saved = taskMapper.findById(task.getId());

        eventPublisher.publish(projectId, saved.getId(), null, 0, EventType.TASK_UPDATED,
            Map.of("action", "CREATED", "taskId", saved.getId(), "title", saved.getTitle(), "status", saved.getStatus()));
        return saved;
    }

    // Task lookup before taking the project lock must not pin an older DAG snapshot.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AfScheduleTask updateTask(Long taskId, UpdateTaskRequest req) {
        AfScheduleTask current = lockProjectAndReloadTask(taskId);
        if (current == null) {
            throw new IllegalArgumentException("任务不存在: taskId=" + taskId);
        }

        if (req.getDependsOnTaskIds() != null) {
            List<AfScheduleTask> projectTasks = taskMapper.findByProjectId(current.getProjectId());
            dagValidator.validateNoCycle(projectTasks, taskId, req.getDependsOnTaskIds());
            current.setDependsOnJson(dagValidator.toJson(req.getDependsOnTaskIds()));
        }
        if (req.getTitle() != null && !req.getTitle().isBlank()) {
            current.setTitle(req.getTitle().trim());
        }
        if (req.getPrompt() != null && !req.getPrompt().isBlank()) {
            current.setPrompt(req.getPrompt().trim());
        }
        if (req.getScheduleType() != null) {
            current.setScheduleType(normalizeScheduleType(req.getScheduleType()));
        }
        String cronExpr = req.getCronExpr() == null ? current.getCronExpr() : req.getCronExpr();
        current.setCronExpr(validateCronExpression(current.getScheduleType(), cronExpr));
        if (req.getScheduledAt() != null) {
            current.setScheduledAt(req.getScheduledAt());
        }
        if (req.getEndAt() != null) {
            current.setEndAt(req.getEndAt());
        }
        validateScheduleWindow(current.getScheduledAt(), current.getEndAt());
        if (req.getMaxBudgetTokens() != null) {
            current.setMaxBudgetTokens(req.getMaxBudgetTokens());
        }
        current.setVersion(req.getVersion());

        int affected = taskMapper.updateWithVersion(current);
        if (affected != 1) {
            throw new OptimisticLockConflictException("日程任务已被其他成员修改，请刷新后重试 (taskId=" + taskId + ")");
        }

        AfScheduleTask updated = taskMapper.findById(taskId);
        eventPublisher.publish(updated.getProjectId(), updated.getId(), updated.getCurrentRunId(), 0,
            EventType.TASK_UPDATED, Map.of("action", "UPDATED", "taskId", updated.getId(), "version", updated.getVersion()));
        return updated;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AfRun triggerNow(Long taskId) {
        AfScheduleTask task = lockProjectAndReloadTask(taskId);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在: taskId=" + taskId);
        }
        if (runMapper.countActiveRunsByTaskId(taskId) > 0) {
            throw new IllegalStateException("该任务已有正在排队、执行中或待审批的活跃 Run，请勿重复启动 (taskId=" + taskId + ")");
        }

        if (!reconciliationService.areDependenciesSatisfied(task)) {
            throw new IllegalStateException("前置依赖任务尚未全部审批合并完成，无法立即启动");
        }
        String key = "task-" + taskId + "-manual-" + UUID.randomUUID().toString().substring(0, 8);
        return reconciliationService.enqueueRunForTask(task, key, null, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteTask(Long taskId) {
        AfScheduleTask task = lockProjectAndReloadTask(taskId);
        if (task == null) return;
        for (AfScheduleTask other : taskMapper.findByProjectId(task.getProjectId())) {
            if (!taskId.equals(other.getId()) && dagValidator.parseDependsOn(other.getDependsOnJson()).contains(taskId)) {
                throw new IllegalStateException("任务仍被排期 #" + other.getId() + " 依赖，请先移除该依赖");
            }
        }
        if (task.getCurrentRunId() != null || !runMapper.findByTaskId(taskId).isEmpty()) {
            throw new IllegalStateException("任务已有执行记录，不能删除");
        }
        if (taskMapper.deleteById(taskId) == 0) return;
        eventPublisher.publish(task.getProjectId(), taskId, null, 0, EventType.TASK_UPDATED,
            Map.of("action", "DELETED", "taskId", taskId));
    }

    private AfScheduleTask lockProjectAndReloadTask(Long taskId) {
        Long projectId = taskMapper.findProjectId(taskId);
        if (projectId == null) {
            return null;
        }
        if (projectMapper.lockByIdForUpdate(projectId) == null) {
            throw new IllegalStateException("任务所属项目已不存在");
        }
        return taskMapper.findById(taskId);
    }

    private static String normalizeScheduleType(String scheduleType) {
        return "CRON".equalsIgnoreCase(scheduleType) ? "CRON" : "ONCE";
    }

    private static void validateScheduleWindow(LocalDateTime scheduledAt, LocalDateTime endAt) {
        if (endAt.isBefore(scheduledAt)) {
            throw new IllegalArgumentException("结束时间不能早于开始时间");
        }
    }

    private static String validateCronExpression(String scheduleType, String cronExpr) {
        if (!"CRON".equalsIgnoreCase(scheduleType)) {
            return null;
        }
        if (cronExpr == null || cronExpr.isBlank()) {
            throw new IllegalArgumentException("周期排期（CRON）必须填写有效的 6 位 Cron 表达式");
        }
        String normalized = cronExpr.trim();
        CronExpression.parse(normalized);
        return normalized;
    }

    public static class OptimisticLockConflictException extends RuntimeException {
        public OptimisticLockConflictException(String message) {
            super(message);
        }
    }
}
