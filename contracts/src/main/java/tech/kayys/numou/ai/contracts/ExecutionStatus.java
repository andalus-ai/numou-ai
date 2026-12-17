package tech.kayys.numou.ai.contracts;

/** Transport-neutral execution lifecycle states. */
public enum ExecutionStatus {
    QUEUED,
    RUNNING,
    WAITING_FOR_APPROVAL,
    PAUSE_REQUESTED,
    PAUSED,
    CANCEL_REQUESTED,
    CANCELLED,
    SUCCEEDED,
    FAILED,
    EXPIRED,
    RECOVERY_REQUIRED
}
