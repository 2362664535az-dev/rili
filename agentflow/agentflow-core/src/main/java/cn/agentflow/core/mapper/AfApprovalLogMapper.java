package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfApprovalLog;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AfApprovalLogMapper {

    @Insert("INSERT INTO af_approval_log (task_id, run_id, reviewer_id, decision, comment, merge_commit_sha) " +
            "VALUES (#{taskId}, #{runId}, #{reviewerId}, #{decision}, #{comment}, #{mergeCommitSha})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AfApprovalLog log);

    @Select("SELECT * FROM af_approval_log WHERE run_id = #{runId} ORDER BY id DESC")
    List<AfApprovalLog> findByRunId(@Param("runId") Long runId);
}
