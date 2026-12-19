package tech.kayys.numou.ai.core.invocation;

/** Internal signal for deadline expiry or cooperative cancellation. */
public final class InvocationTerminatedException extends RuntimeException {
    public enum Reason { DEADLINE_EXCEEDED, CANCELLED }
    private final Reason reason;

    public InvocationTerminatedException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
