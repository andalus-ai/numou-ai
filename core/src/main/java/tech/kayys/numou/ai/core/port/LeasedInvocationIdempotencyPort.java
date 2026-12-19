package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Lease- and fencing-aware idempotency contract for mutating invocations.
 *
 * Implementations must make each transition atomic across nodes, use a
 * monotonically increasing fencing token per identity, and compare the full
 * identity/fingerprint/claim/token tuple on every owner-only operation.
 * Lease expiry alone must never authorize a second domain dispatch.
 */
public interface LeasedInvocationIdempotencyPort {
    Acquisition acquire(InvocationIdentity identity, RequestFingerprint fingerprint,
                        Duration leaseDuration, Instant now);

    Lease renew(Lease lease, Duration leaseDuration, Instant now);

    Lease markDispatchStarted(Lease lease, Instant now);

    void markOutcomeUnknown(Lease lease, Instant now);

    void complete(Lease lease, CapabilityOperationPort.OperationResult result, Instant now);

    enum AcquisitionStatus {
        ACQUIRED,
        COMPLETED,
        IN_PROGRESS,
        CONFLICT,
        RECOVERY_REQUIRED
    }

    record Acquisition(AcquisitionStatus status, Lease lease,
                       CapabilityOperationPort.OperationResult replayResult) {
        public Acquisition {
            Objects.requireNonNull(status, "status");
            if ((status == AcquisitionStatus.ACQUIRED) != (lease != null)) {
                throw new IllegalArgumentException("Only ACQUIRED contains a lease");
            }
            if ((status == AcquisitionStatus.COMPLETED) != (replayResult != null)) {
                throw new IllegalArgumentException("Only COMPLETED contains a replay result");
            }
        }
    }

    /**
     * Opaque ownership proof. Adapters should additionally protect the token
     * against tampering at their persistence boundary; it is not an auth token.
     */
    record Lease(InvocationIdentity identity, RequestFingerprint fingerprint,
                 String claimId, long fencingToken, Instant expiresAt,
                 DispatchState dispatchState) {
        public Lease {
            Objects.requireNonNull(identity, "identity");
            Objects.requireNonNull(fingerprint, "fingerprint");
            claimId = required(claimId, "claimId");
            if (fencingToken < 1) throw new IllegalArgumentException("fencingToken must be positive");
            Objects.requireNonNull(expiresAt, "expiresAt");
            Objects.requireNonNull(dispatchState, "dispatchState");
        }
    }

    enum DispatchState {
        CLAIMED_NOT_DISPATCHED,
        DISPATCH_STARTED,
        OUTCOME_UNKNOWN
    }

    private static String required(String value, String field) {
        Objects.requireNonNull(value, field);
        String normalized = value.trim();
        if (normalized.isEmpty() || normalized.length() > 128) {
            throw new IllegalArgumentException(field + " must contain 1..128 characters");
        }
        return normalized;
    }
}
