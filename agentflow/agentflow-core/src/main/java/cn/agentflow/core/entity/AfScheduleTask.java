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
public class AfScheduleTask {
    private Long id;
    private Long projectId;
    private Long creatorId;
    private String title;
    private String prompt;
    private String scheduleType;
    private String cronExpr;
    private LocalDateTime scheduledAt;
    private LocalDateTime endAt;
    private String dependsOnJson;
    private String status;
    private Long currentRunId;
    private Long maxBudgetTokens;
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
