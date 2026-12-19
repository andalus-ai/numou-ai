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
        DOMAIN_REJECTED,
        DOMAIN_CONFLICT,
        DOMAIN_UNAVAILABLE,
        DEADLINE_EXCEEDED,
        CANCELLED,
        AUDIT_UNAVAILABLE
    }

    private final Code code;
    private final boolean retryable;

    public CapabilityInvocationException(Code code, String message) {
        super(message);
        this(code, message, null, false);
    }

    public CapabilityInvocationException(Code code, String message, Throwable cause) {
        this(code, message, cause, false);
    }

    public CapabilityInvocationException(Code code, String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }

    public boolean retryable() { return retryable; }

    public Code code() {
        return code;
    }
}
