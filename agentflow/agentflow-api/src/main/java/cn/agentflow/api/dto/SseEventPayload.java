package cn.agentflow.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SseEventPayload {
    private Long id;
    private Long projectId;
    private Long taskId;
    private Long runId;
    private Integer seq;
    private String eventType;
    private Map<String, Object> payload;
    private LocalDateTime createdAt;
}
