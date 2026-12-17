package tech.kayys.numou.ai.core.invocation;

/** Safe, stable failure categories for capability invocation. */
public final class CapabilityInvocationException extends RuntimeException {
    public enum Code {
        CAPABILITY_UNAVAILABLE,
        OPERATION_NOT_FOUND,
        UNAUTHENTICATED_CONTEXT,
        FORBIDDEN,
        AUTHORIZATION_UNAVAILABLE,
        APPROVAL_REQUIRED,
        APPROVAL_REJECTED,
        APPROVAL_EXPIRED,
        APPROVAL_BINDING_MISMATCH,
        APPROVAL_ALREADY_CONSUMED,
        APPROVAL_UNAVAILABLE,
        INVALID_REQUEST,
        INPUT_SCHEMA_INVALID,
        INPUT_SCHEMA_UNAVAILABLE,
        IDEMPOTENCY_KEY_REQUIRED,
        IDEMPOTENCY_CONFLICT,
        IDEMPOTENCY_IN_PROGRESS,
        IDEMPOTENCY_UNAVAILABLE,
        DOMAIN_OPERATION_FAILED,
        AUDIT_UNAVAILABLE
    }

    private final Code code;

    public CapabilityInvocationException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public CapabilityInvocationException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
