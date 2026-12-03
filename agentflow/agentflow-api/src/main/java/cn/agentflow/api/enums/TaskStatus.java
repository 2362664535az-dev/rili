package cn.agentflow.api.enums;

public enum TaskStatus {
    SCHEDULED,
    PENDING_DEPS,
    QUEUED,
    RUNNING,
    WAITING_APPROVAL,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
