package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfScheduleTask;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Mapper
public interface AfScheduleTaskMapper {

    @Select("SELECT * FROM af_schedule_task WHERE id = #{id}")
    AfScheduleTask findById(@Param("id") Long id);

    @Select("SELECT project_id FROM af_schedule_task WHERE id = #{id}")
    Long findProjectId(@Param("id") Long id);

    @Select("SELECT * FROM af_schedule_task WHERE project_id = #{projectId} ORDER BY scheduled_at ASC, id ASC")
    List<AfScheduleTask> findByProjectId(@Param("projectId") Long projectId);

    // Rescheduling retains the successful current Run. Its approval remains valid
    // for dependencies until the next scheduled occurrence becomes due.
    @Select("""
        SELECT task.id
        FROM af_schedule_task task
        LEFT JOIN af_run run ON run.id = task.current_run_id
            AND run.task_id = task.id AND run.project_id = task.project_id
        WHERE task.project_id = #{projectId}
          AND (task.status = 'SUCCEEDED'
               OR (task.schedule_type = 'CRON' AND task.status = 'SCHEDULED'
                   AND task.scheduled_at > NOW() AND run.status = 'SUCCEEDED'))
        """)
    Set<Long> findSatisfiedDependencyIds(@Param("projectId") Long projectId);

    @Select("SELECT * FROM af_schedule_task WHERE project_id = #{projectId} " +
            "AND scheduled_at >= #{from} AND scheduled_at <= #{to} ORDER BY scheduled_at ASC, id ASC")
    List<AfScheduleTask> findByProjectIdAndRange(@Param("projectId") Long projectId,
                                                 @Param("from") LocalDateTime from,
                                                 @Param("to") LocalDateTime to);

    @Select("SELECT * FROM af_schedule_task " +
            "WHERE status IN ('SCHEDULED', 'PENDING_DEPS') AND scheduled_at <= NOW() " +
            "ORDER BY scheduled_at ASC, id ASC LIMIT #{limit}")
    List<AfScheduleTask> findDueTasks(@Param("limit") int limit);

    @Select("SELECT * FROM af_schedule_task WHERE id = #{id} " +
            "AND status IN ('SCHEDULED', 'PENDING_DEPS') AND scheduled_at <= NOW()")
    AfScheduleTask findDueTaskById(@Param("id") Long id);

    @Select("SELECT * FROM af_schedule_task " +
            "WHERE status IN ('SCHEDULED', 'PENDING_DEPS') AND scheduled_at <= NOW() " +
            "AND (scheduled_at > #{afterScheduledAt} OR (scheduled_at = #{afterScheduledAt} AND id > #{afterId})) " +
            "ORDER BY scheduled_at ASC, id ASC LIMIT #{limit}")
    List<AfScheduleTask> findDueTasksAfter(@Param("afterScheduledAt") LocalDateTime afterScheduledAt,
                                         @Param("afterId") Long afterId,
                                         @Param("limit") int limit);

    @Select("SELECT * FROM af_schedule_task WHERE project_id = #{projectId} AND status = 'PENDING_DEPS'")
    List<AfScheduleTask> findPendingDepsByProject(@Param("projectId") Long projectId);

    @Insert("INSERT INTO af_schedule_task " +
            "(project_id, creator_id, title, prompt, schedule_type, cron_expr, scheduled_at, end_at, depends_on_json, status, max_budget_tokens, version) " +
            "VALUES (#{projectId}, #{creatorId}, #{title}, #{prompt}, #{scheduleType}, #{cronExpr}, #{scheduledAt}, #{endAt}, #{dependsOnJson}, #{status}, #{maxBudgetTokens}, 0)")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AfScheduleTask task);

    @Update("UPDATE af_schedule_task " +
            "SET title = #{title}, prompt = #{prompt}, schedule_type = #{scheduleType}, cron_expr = #{cronExpr}, " +
            "    scheduled_at = #{scheduledAt}, end_at = #{endAt}, " +
            "    depends_on_json = #{dependsOnJson}, max_budget_tokens = #{maxBudgetTokens}, version = version + 1 " +
            "WHERE id = #{id} AND version = #{version}")
    int updateWithVersion(AfScheduleTask task);

    @Update("UPDATE af_schedule_task SET scheduled_at = #{nextScheduledAt}, end_at = #{nextEndAt}, " +
            "status = 'SCHEDULED', version = version + 1 WHERE id = #{id} AND current_run_id = #{runId}")
    int rescheduleCronTaskIfCurrentRun(@Param("id") Long id,
                                      @Param("runId") Long runId,
                                      @Param("nextScheduledAt") LocalDateTime nextScheduledAt,
                                      @Param("nextEndAt") LocalDateTime nextEndAt);

    @Update("UPDATE af_schedule_task SET status = #{status}, current_run_id = #{runId}, version = version + 1 " +
            "WHERE id = #{id}")
    int updateStatusAndRunId(@Param("id") Long id, @Param("status") String status, @Param("runId") Long runId);

    @Update("UPDATE af_schedule_task SET status = #{status}, version = version + 1 WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") String status);

    /**
     * Guarded task status update: only mutates the Task if {@code runId} is still its {@code current_run_id},
     * preventing a stale historical Run from overwriting a newer Run's Task state.
     */
    @Update("UPDATE af_schedule_task SET status = #{status}, version = version + 1 " +
            "WHERE id = #{id} AND current_run_id = #{runId}")
    int updateStatusIfCurrentRun(@Param("id") Long id, @Param("runId") Long runId, @Param("status") String status);

    @Update("UPDATE af_schedule_task SET status = 'PENDING_DEPS', version = version + 1 " +
            "WHERE id = #{id} AND status = 'SCHEDULED' AND scheduled_at <= NOW() AND version = #{version}")
    int markPendingDependencies(@Param("id") Long id, @Param("version") Integer version);

    @Delete("DELETE FROM af_schedule_task WHERE id = #{id}")
    int deleteById(@Param("id") Long id);
}
