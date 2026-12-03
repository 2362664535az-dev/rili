package cn.agentflow.core.service;

import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;

import java.time.Duration;
import java.time.LocalDateTime;

/** Shared next-occurrence handling for normal approval and post-merge crash recovery. */
@Slf4j
final class CronTaskRescheduler {

    private CronTaskRescheduler() {}

    static String advanceNextOccurrence(AfScheduleTaskMapper taskMapper, AfScheduleTask task, Long runId) {
        if (task == null || !"CRON".equalsIgnoreCase(task.getScheduleType())
            || task.getCronExpr() == null || task.getCronExpr().isBlank()) {
            return null;
        }

        LocalDateTime nextStart;
        LocalDateTime nextEnd;
        try {
            nextStart = CronExpression.parse(task.getCronExpr()).next(LocalDateTime.now());
            if (nextStart == null) return null;
            Duration duration = Duration.between(task.getScheduledAt(), task.getEndAt());
            if (duration.isNegative() || duration.isZero()) duration = Duration.ofHours(1);
            nextEnd = nextStart.plus(duration);
        } catch (RuntimeException e) {
            log.warn("[CronReschedule] Failed calculating next occurrence for task {}: {}", task.getId(), e.getMessage());
            return null;
        }

        // Keep persistence failures visible to the enclosing finalization transaction.
        int updated = taskMapper.rescheduleCronTaskIfCurrentRun(task.getId(), runId, nextStart, nextEnd);
        return updated == 1 ? nextStart.toString() : null;
    }
}
