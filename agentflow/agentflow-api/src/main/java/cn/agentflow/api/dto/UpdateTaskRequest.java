package cn.agentflow.api.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class UpdateTaskRequest {
    @NotNull(message = "必须携带乐观锁版本号 version")
    private Integer version;

    private String title;
    private String prompt;
    private String scheduleType;
    private String cronExpr;
    private LocalDateTime scheduledAt;
    private LocalDateTime endAt;
    private List<Long> dependsOnTaskIds;
    private Long maxBudgetTokens;
}
