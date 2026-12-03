package cn.agentflow.core.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AfUsage {
    private Long id;
    private String requestId;
    private Long projectId;
    private Long taskId;
    private Long runId;
    private String model;
    private Long inputTokens;
    private Long outputTokens;
    private BigDecimal costUsd;
    private LocalDateTime createdAt;
}
