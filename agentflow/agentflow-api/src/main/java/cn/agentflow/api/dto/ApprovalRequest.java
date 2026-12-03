package cn.agentflow.api.dto;

import lombok.Data;

@Data
public class ApprovalRequest {
    private Long reviewerId;
    private String comment;
}
