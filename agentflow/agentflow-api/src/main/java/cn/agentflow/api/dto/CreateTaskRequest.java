package cn.agentflow.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class CreateTaskRequest {
    private Long creatorId;

    @NotBlank(message = "任务标题不能为空")
    private String title;

    @NotBlank(message = "任务 Prompt 不能为空")
    private String prompt;

    /** ONCE or CRON */
    private String scheduleType = "ONCE";

    /** Optional Spring 6-field cron expression when scheduleType = CRON */
    private String cronExpr;

    @NotNull(message = "预约开始时间不能为空")
    private LocalDateTime scheduledAt;

    @NotNull(message = "预约结束时间不能为空")
    private LocalDateTime endAt;

    private List<Long> dependsOnTaskIds;

    @Min(1000)
    private Long maxBudgetTokens = 200000L;
}
