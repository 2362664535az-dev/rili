package cn.agentflow.core.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AfAgentEvent {
    private Long id;
    private Long projectId;
    private Long taskId;
    private Long runId;
    private Integer seq;
    private String eventType;
    private String payloadJson;
    private LocalDateTime createdAt;
}
