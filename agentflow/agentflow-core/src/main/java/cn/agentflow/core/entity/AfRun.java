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
public class AfRun {
    private Long id;
    private Long taskId;
    private Long projectId;
    private String idempotencyKey;
    private Integer attemptNo;
    private Integer maxAttempts;
    private LocalDateTime nextRetryAt;
    private String status;
    private String branchName;
    private String worktreePath;
    private String containerId;
    private String claudeSessionId;
    private String diffSummaryJson;
    private String diffContent;
    private String summaryOutput;
    private String reviewComment;
    private Long reviewerId;
    private Long leaseToken;
    private String leaseOwner;
    private LocalDateTime leaseUntil;
    private Integer version;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
