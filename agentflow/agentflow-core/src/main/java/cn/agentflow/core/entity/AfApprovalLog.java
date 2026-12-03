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
public class AfApprovalLog {
    private Long id;
    private Long taskId;
    private Long runId;
    private Long reviewerId;
    private String decision;
    private String comment;
    private String mergeCommitSha;
    private LocalDateTime createdAt;
}
