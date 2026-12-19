package tech.kayys.numou.ai.core.invocation;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Trusted, per-invocation deadline and cooperative cancellation control. */
public record InvocationControl(Instant deadlineAt, CancellationSignal cancellation) {
    public static final Duration DEFAULT_MAX_DURATION = Duration.ofSeconds(30);
    public static final Duration MAX_ALLOWED_DURATION = Duration.ofMinutes(5);

    public InvocationControl {
        Objects.requireNonNull(deadlineAt, "deadlineAt");
        Objects.requireNonNull(cancellation, "cancellation");
        if (deadlineAt.equals(Instant.MIN) || deadlineAt.equals(Instant.MAX)
                || deadlineAt.isAfter(Instant.now().plus(MAX_ALLOWED_DURATION))) {
            throw new IllegalArgumentException("deadlineAt must be finite and no more than five minutes ahead");
        }
    }

    public static InvocationControl defaultControl() {
        return new InvocationControl(Instant.now().plus(DEFAULT_MAX_DURATION), CancellationSignal.NONE);
    }

    /** Remaining budget for downstream timeout propagation; zero when expired. */
    public Duration remaining() {
        Duration remaining = Duration.between(Instant.now(), deadlineAt);
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    public void check() {
        if (cancellation.isCancellationRequested()) {
            throw new InvocationTerminatedException(InvocationTerminatedException.Reason.CANCELLED);
        }
        if (!Instant.now().isBefore(deadlineAt)) {
            throw new InvocationTerminatedException(InvocationTerminatedException.Reason.DEADLINE_EXCEEDED);
        }
    }
}
