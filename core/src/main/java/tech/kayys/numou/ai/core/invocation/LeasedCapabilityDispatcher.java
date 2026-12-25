package tech.kayys.numou.ai.core.invocation;

import tech.kayys.numou.ai.core.port.CapabilityOperationPort;
import tech.kayys.numou.ai.core.port.LeasedInvocationIdempotencyPort;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Executes one already-authorized, schema-validated mutating invocation under
 * a fenced idempotency lease. This coordinator is deliberately separate from
 * policy orchestration; callers must authorize and validate before acquiring.
 */
public final class LeasedCapabilityDispatcher {
    public static final Duration DEFAULT_LEASE_DURATION = Duration.ofSeconds(30);

    private final LeasedInvocationIdempotencyPort idempotency;
    private final CapabilityOperationPort operations;
    private final Clock clock;
    private final Duration leaseDuration;

    public LeasedCapabilityDispatcher(LeasedInvocationIdempotencyPort idempotency,
                                      CapabilityOperationPort operations) {
        this(idempotency, operations, Clock.systemUTC(), DEFAULT_LEASE_DURATION);
    }

    public LeasedCapabilityDispatcher(LeasedInvocationIdempotencyPort idempotency,
                                      CapabilityOperationPort operations,
                                      Clock clock, Duration leaseDuration) {
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.leaseDuration = Objects.requireNonNull(leaseDuration, "leaseDuration");
        if (leaseDuration.isZero() || leaseDuration.isNegative()) {
            throw new IllegalArgumentException("leaseDuration must be positive");
        }
    }

    public CapabilityOperationPort.OperationResult dispatch(
            CapabilityOperationPort.OperationInvocation invocation) {
        return dispatch(invocation, ignored -> { });
    }

    /**
     * The decision callback runs after the atomic store decision and before any
     * dispatch marker or domain call. If it fails, an acquired lease remains
     * CLAIMED_NOT_DISPATCHED and the domain operation is not invoked.
     */
    public CapabilityOperationPort.OperationResult dispatch(
            CapabilityOperationPort.OperationInvocation invocation,
            Consumer<LeasedInvocationIdempotencyPort.AcquisitionStatus> decisionAudit) {
        Objects.requireNonNull(invocation, "invocation");
        Objects.requireNonNull(decisionAudit, "decisionAudit");
        if (invocation.identity() == null || invocation.fingerprint() == null) {
            throw new IllegalArgumentException("A leased mutation requires identity and fingerprint");
        }

        final LeasedInvocationIdempotencyPort.Acquisition acquisition;
        try {
            acquisition = idempotency.acquire(invocation.identity(), invocation.fingerprint(),
                    leaseDuration, clock.instant());
        } catch (RuntimeException exception) {
            throw unavailable("Invocation lease could not be acquired", exception);
        }
        if (acquisition == null || acquisition.status() == null) {
            throw unavailable("Invocation lease store returned no decision", null);
        }

        // Audit the real store decision before changing lease state or dispatching.
        decisionAudit.accept(acquisition.status());

        switch (acquisition.status()) {
            case COMPLETED:
                return acquisition.replayResult();
            case IN_PROGRESS:
                throw new CapabilityInvocationException(
                        CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS,
                        "An invocation with this key is already in progress");
            case CONFLICT:
                throw new CapabilityInvocationException(
                        CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT,
                        "The idempotency key was already used for a different request");
            case RECOVERY_REQUIRED:
                throw new CapabilityInvocationException(
                        CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                        "The previous invocation requires reconciliation before retry");
            case ACQUIRED:
                break;
        }

        var lease = acquisition.lease();
        // If the caller is already terminated, retain the safe
        // CLAIMED_NOT_DISPATCHED state; recovery may prove no domain call occurred.
        invocation.control().check();
        try {
            // Persist the dispatch boundary before calling domain code. A crash
            // after this transition is ambiguous and must be reconciled.
            lease = idempotency.markDispatchStarted(lease, clock.instant());
            if (lease == null || lease.dispatchState()
                    != LeasedInvocationIdempotencyPort.DispatchState.DISPATCH_STARTED) {
                throw new IllegalStateException("Lease store did not confirm dispatch ownership");
            }
            invocation.control().check();
            CapabilityOperationPort.OperationInvocation fencedInvocation =
                    invocation.withFencingToken(lease.fencingToken());
            CapabilityOperationPort.OperationResult result = switch (invocation.operation().kind()) {
                case READ -> throw new IllegalArgumentException("READ must not use leased mutation dispatch");
                case PROPOSE -> operations.propose(fencedInvocation);
                case EXECUTE -> operations.execute(fencedInvocation);
            };
            idempotency.complete(lease, Objects.requireNonNull(result, "operation result"), clock.instant());
            return result;
        } catch (RuntimeException exception) {
            try {
                idempotency.markOutcomeUnknown(lease, clock.instant());
            } catch (RuntimeException leaseFailure) {
                exception.addSuppressed(leaseFailure);
            }
            if (exception instanceof CapabilityInvocationException invocationFailure) {
                throw invocationFailure;
            }
            throw new CapabilityInvocationException(
                    CapabilityInvocationException.Code.DOMAIN_OPERATION_FAILED,
                    "The domain operation outcome requires reconciliation", exception, false);
        }
    }

    private static CapabilityInvocationException unavailable(String message, Throwable cause) {
        return new CapabilityInvocationException(
                CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE, message, cause, true);
    }
}
