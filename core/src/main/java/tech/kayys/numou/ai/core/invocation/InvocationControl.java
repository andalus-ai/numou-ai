package tech.kayys.numou.ai.core.invocation;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Trusted, per-invocation deadline and cooperative cancellation control. */
public record InvocationControl(Instant deadlineAt, CancellationSignal cancellation) {
    public static final Duration DEFAULT_MAX_DURATION = Duration.ofSeconds(30);

    public InvocationControl {
        Objects.requireNonNull(deadlineAt, "deadlineAt");
        Objects.requireNonNull(cancellation, "cancellation");
        if (deadlineAt.equals(Instant.MIN) || deadlineAt.equals(Instant.MAX)) {
            throw new IllegalArgumentException("deadlineAt must be a finite instant");
        }
    }

    public static InvocationControl defaultControl() {
        return new InvocationControl(Instant.now().plus(DEFAULT_MAX_DURATION), CancellationSignal.NONE);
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
