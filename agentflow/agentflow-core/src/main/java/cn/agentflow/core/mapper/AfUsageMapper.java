package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfUsage;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AfUsageMapper {

    @Insert("INSERT IGNORE INTO af_usage (request_id, project_id, task_id, run_id, model, input_tokens, output_tokens, cost_usd) " +
            "VALUES (#{requestId}, #{projectId}, #{taskId}, #{runId}, #{model}, #{inputTokens}, #{outputTokens}, #{costUsd})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertIgnore(AfUsage usage);

    @Select("SELECT IFNULL(SUM(input_tokens + output_tokens), 0) FROM af_usage " +
            "WHERE project_id = #{projectId} AND created_at >= CURDATE()")
    long sumTodayTokensByProject(@Param("projectId") Long projectId);

    @Select("SELECT IFNULL(SUM(input_tokens + output_tokens), 0) FROM af_usage WHERE run_id = #{runId}")
    long sumTokensByRun(@Param("runId") Long runId);

    @Select("SELECT * FROM af_usage WHERE project_id = #{projectId} ORDER BY id DESC LIMIT #{limit}")
    List<AfUsage> findRecentByProject(@Param("projectId") Long projectId, @Param("limit") int limit);
}
