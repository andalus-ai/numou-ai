package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Atomic recovery boundary for abandoned mutating invocations.
 *
 * Implementations must use lease ownership and monotonically increasing fencing
 * tokens. A stale worker must not be able to dispatch, renew, or complete a claim
 * after recovery has advanced its fence. Finding an expired lease alone never
 * authorizes redispatch.
 *
 * The domain outcome supplied to reconcile must come from the authoritative
 * domain service or its durable transaction/outbox record, never from a timeout,
 * exception message, or model assertion.
 */
public interface InvocationRecoveryPort {
    List<RecoveryCandidate> findExpiredClaims(Instant now, int limit);

    RecoveryDecision reconcile(RecoveryCandidate candidate, AuthoritativeOutcome outcome);

    record RecoveryCandidate(
            InvocationIdentity identity,
            RequestFingerprint fingerprint,
            String claimId,
            long fencingToken,
            Instant leaseExpiresAt,
            DispatchState dispatchState) {
        public RecoveryCandidate {
            Objects.requireNonNull(identity, "identity");
            Objects.requireNonNull(fingerprint, "fingerprint");
            claimId = required(claimId, "claimId");
            if (fencingToken < 1) throw new IllegalArgumentException("fencingToken must be positive");
            Objects.requireNonNull(leaseExpiresAt, "leaseExpiresAt");
            Objects.requireNonNull(dispatchState, "dispatchState");
        }
    }

    enum DispatchState {
        CLAIMED_NOT_DISPATCHED,
        DISPATCH_STARTED,
        OUTCOME_UNKNOWN
    }

    record AuthoritativeOutcome(Status status, CapabilityOperationPort.OperationResult committedResult) {
        public AuthoritativeOutcome {
            Objects.requireNonNull(status, "status");
            if ((status == Status.COMMITTED) != (committedResult != null)) {
                throw new IllegalArgumentException("Only COMMITTED outcomes require a result");
            }
        }

        public static AuthoritativeOutcome committed(CapabilityOperationPort.OperationResult result) {
            return new AuthoritativeOutcome(Status.COMMITTED, Objects.requireNonNull(result, "result"));
        }

        public static AuthoritativeOutcome notCommitted() {
            return new AuthoritativeOutcome(Status.NOT_COMMITTED, null);
        }

        public static AuthoritativeOutcome unknown() {
            return new AuthoritativeOutcome(Status.UNKNOWN, null);
        }

        public enum Status { COMMITTED, NOT_COMMITTED, UNKNOWN }
    }

    enum RecoveryDecision {
        COMPLETED,
        RETRY_PERMITTED,
        MANUAL_REVIEW_REQUIRED,
        STALE_CLAIM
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
