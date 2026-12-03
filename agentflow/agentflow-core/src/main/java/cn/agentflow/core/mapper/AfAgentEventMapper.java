package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfAgentEvent;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AfAgentEventMapper {

    @Insert("INSERT INTO af_agent_event (project_id, task_id, run_id, seq, event_type, payload_json) " +
            "VALUES (#{projectId}, #{taskId}, #{runId}, #{seq}, #{eventType}, #{payloadJson})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AfAgentEvent event);

    @Select("SELECT * FROM af_agent_event WHERE project_id = #{projectId} AND id > #{lastEventId} ORDER BY id ASC LIMIT #{limit}")
    List<AfAgentEvent> findByProjectAfterId(@Param("projectId") Long projectId,
                                            @Param("lastEventId") Long lastEventId,
                                            @Param("limit") int limit);

    @Select("SELECT * FROM af_agent_event WHERE run_id = #{runId} ORDER BY seq ASC, id ASC")
    List<AfAgentEvent> findByRunId(@Param("runId") Long runId);

    @Select("SELECT IFNULL(MAX(seq), 0) FROM af_agent_event WHERE run_id = #{runId}")
    int findMaxSeqByRunId(@Param("runId") Long runId);
}
