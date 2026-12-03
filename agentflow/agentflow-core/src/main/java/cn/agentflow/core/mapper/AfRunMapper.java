package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfRun;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AfRunMapper {

    @Select("SELECT * FROM af_run WHERE id = #{id}")
    AfRun findById(@Param("id") Long id);

    @Select("SELECT * FROM af_run WHERE task_id = #{taskId} ORDER BY id DESC")
    List<AfRun> findByTaskId(@Param("taskId") Long taskId);

    @Select("SELECT * FROM af_run WHERE project_id = #{projectId} ORDER BY id DESC LIMIT #{limit}")
    List<AfRun> findRecentByProjectId(@Param("projectId") Long projectId, @Param("limit") int limit);

    /**
     * Multi-project fair Round-Robin selection using MySQL 8+ window function
     * to prevent a single budget-exhausted or quota-full project from causing Head-of-Line blocking.
     */
    @Select("SELECT id FROM (" +
            "  SELECT id, ROW_NUMBER() OVER (PARTITION BY project_id ORDER BY id ASC) AS rn " +
            "  FROM af_run " +
            "  WHERE status = 'READY' AND (next_retry_at IS NULL OR next_retry_at <= NOW())" +
            ") ranked " +
            "ORDER BY rn ASC, id ASC LIMIT #{limit}")
    List<Long> findReadyRunIds(@Param("limit") int limit);

    @Select("SELECT * FROM af_run WHERE status = 'RUNNING' AND lease_until < NOW() LIMIT #{limit}")
    List<AfRun> findExpiredRunningRuns(@Param("limit") int limit);

    /**
     * Finds runs stuck in MERGING longer than timeoutSeconds (e.g., server crashed between git merge and DB write).
     */
    @Select("SELECT * FROM af_run WHERE status = 'MERGING' " +
            "AND updated_at < DATE_SUB(NOW(), INTERVAL #{timeoutSeconds} SECOND) LIMIT #{limit}")
    List<AfRun> findStuckMergingRuns(@Param("timeoutSeconds") int timeoutSeconds, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM af_run WHERE task_id = #{taskId} " +
            "AND status IN ('READY', 'RUNNING', 'WAITING_APPROVAL', 'MERGING')")
    int countActiveRunsByTaskId(@Param("taskId") Long taskId);

    @Select("SELECT COUNT(*) FROM af_run WHERE project_id = #{projectId} AND status = 'RUNNING'")
    int countRunningByProject(@Param("projectId") Long projectId);

    @Update("UPDATE af_run SET next_retry_at = DATE_ADD(NOW(), INTERVAL #{backoffSeconds} SECOND) " +
            "WHERE id = #{runId} AND status = 'READY'")
    int deferReadyRun(@Param("runId") Long runId, @Param("backoffSeconds") int backoffSeconds);

    @Insert("INSERT IGNORE INTO af_run " +
            "(task_id, project_id, idempotency_key, attempt_no, max_attempts, next_retry_at, status, branch_name, claude_session_id, review_comment, lease_token, version) " +
            "VALUES (#{taskId}, #{projectId}, #{idempotencyKey}, 0, IFNULL(#{maxAttempts}, 3), NULL, #{status}, #{branchName}, #{claudeSessionId}, #{reviewComment}, 0, 0)")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertIgnore(AfRun run);

    @Select("SELECT * FROM af_run WHERE idempotency_key = #{key}")
    AfRun findByIdempotencyKey(@Param("key") String key);

    /**
     * Atomic CAS lease acquisition with deterministic Fencing Token (expectedLeaseToken -> expectedLeaseToken + 1).
     * Requiring expectedLeaseToken binds the claimed generation directly to this call without a racy follow-up SELECT.
     */
    @Update("UPDATE af_run " +
            "SET status = 'RUNNING', " +
            "    lease_token = lease_token + 1, " +
            "    lease_owner = #{workerId}, " +
            "    lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND), " +
            "    attempt_no = attempt_no + 1, " +
            "    next_retry_at = NULL, " +
            "    started_at = IFNULL(started_at, NOW()), " +
            "    version = version + 1 " +
            "WHERE id = #{runId} AND status = 'READY' " +
            "  AND version = #{expectedVersion} AND lease_token = #{expectedLeaseToken}")
    int claimLeaseCas(@Param("runId") Long runId,
                      @Param("expectedVersion") Integer expectedVersion,
                      @Param("expectedLeaseToken") Long expectedLeaseToken,
                      @Param("workerId") String workerId,
                      @Param("leaseSeconds") int leaseSeconds);

    /**
     * Heartbeat lease renewal guarded by both Fencing Token AND active lease window (lease_until >= NOW()).
     */
    @Update("UPDATE af_run " +
            "SET lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND) " +
            "WHERE id = #{runId} AND status = 'RUNNING' " +
            "  AND lease_token = #{leaseToken} AND lease_until >= NOW()")
    int renewLease(@Param("runId") Long runId,
                   @Param("leaseToken") Long leaseToken,
                   @Param("leaseSeconds") int leaseSeconds);

    @Update("UPDATE af_run SET branch_name = #{branchName}, worktree_path = #{worktreePath}, container_id = #{containerId} " +
            "WHERE id = #{runId} AND status = 'RUNNING' AND lease_token = #{leaseToken} AND lease_until >= NOW()")
    int updateRuntimeContext(@Param("runId") Long runId,
                             @Param("leaseToken") Long leaseToken,
                             @Param("branchName") String branchName,
                             @Param("worktreePath") String worktreePath,
                             @Param("containerId") String containerId);

    @Update("UPDATE af_run SET claude_session_id = #{sessionId} " +
            "WHERE id = #{runId} AND status = 'RUNNING' AND lease_token = #{leaseToken} AND lease_until >= NOW()")
    int updateSessionIdWithFence(@Param("runId") Long runId,
                                 @Param("leaseToken") Long leaseToken,
                                 @Param("sessionId") String sessionId);

    /**
     * Final execution completion guarded by Fencing Token AND valid lease window (prevents expired zombie overwrite).
     */
    @Update("UPDATE af_run " +
            "SET status = #{nextStatus}, " +
            "    diff_summary_json = #{diffSummaryJson}, " +
            "    diff_content = #{diffContent}, " +
            "    summary_output = #{summaryOutput}, " +
            "    container_id = NULL, " +
            "    finished_at = NOW(), " +
            "    version = version + 1 " +
            "WHERE id = #{runId} AND status = 'RUNNING' " +
            "  AND lease_token = #{leaseToken} AND lease_until >= NOW()")
    int completeWithFence(@Param("runId") Long runId,
                          @Param("leaseToken") Long leaseToken,
                          @Param("nextStatus") String nextStatus,
                          @Param("diffSummaryJson") String diffSummaryJson,
                          @Param("diffContent") String diffContent,
                          @Param("summaryOutput") String summaryOutput);

    /**
     * Reclaim expired lease after worker crash with exponential backoff delay.
     */
    @Update("UPDATE af_run " +
            "SET status = 'READY', lease_owner = NULL, lease_until = NULL, container_id = NULL, " +
            "    next_retry_at = DATE_ADD(NOW(), INTERVAL #{backoffSeconds} SECOND), version = version + 1 " +
            "WHERE id = #{runId} AND status = 'RUNNING' AND lease_token = #{expectedLeaseToken} AND lease_until < NOW()")
    int reclaimExpiredLeaseWithBackoff(@Param("runId") Long runId,
                                       @Param("expectedLeaseToken") Long expectedLeaseToken,
                                       @Param("backoffSeconds") int backoffSeconds);

    /**
     * Poison-pill dead-letter transition when attempt_no >= max_attempts.
     */
    @Update("UPDATE af_run " +
            "SET status = 'FAILED', lease_owner = NULL, lease_until = NULL, container_id = NULL, " +
            "    summary_output = #{reason}, finished_at = NOW(), version = version + 1 " +
            "WHERE id = #{runId} AND status = 'RUNNING' AND lease_token = #{expectedLeaseToken} AND lease_until < NOW()")
    int markDeadLetterExpiredLease(@Param("runId") Long runId,
                                   @Param("expectedLeaseToken") Long expectedLeaseToken,
                                   @Param("reason") String reason);

    @Update("UPDATE af_run SET status = #{newStatus}, reviewer_id = #{reviewerId}, review_comment = #{comment}, version = version + 1 " +
            "WHERE id = #{runId} AND status = #{expectedStatus}")
    int casUpdateApprovalState(@Param("runId") Long runId,
                               @Param("expectedStatus") String expectedStatus,
                               @Param("newStatus") String newStatus,
                               @Param("reviewerId") Long reviewerId,
                               @Param("comment") String comment);

    @Update("UPDATE af_run SET status = 'CANCELLED', container_id = NULL, finished_at = NOW(), version = version + 1 " +
            "WHERE id = #{runId} AND status IN ('READY', 'RUNNING', 'WAITING_APPROVAL')")
    int cancelRun(@Param("runId") Long runId);
}
