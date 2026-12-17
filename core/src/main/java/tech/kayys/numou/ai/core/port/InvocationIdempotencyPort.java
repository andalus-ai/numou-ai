package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;

import java.util.Objects;

/**
 * Atomic tenant-scoped idempotency store. Implementations must enforce a unique
 * tenantId + idempotencyKey pair, then compare the complete identity and request
 * fingerprint. Capability/operation are bound metadata, not separate key spaces.
 */
public interface InvocationIdempotencyPort {
    ClaimResult claim(InvocationIdentity identity, RequestFingerprint fingerprint);

    /** Persist the successful result only if identity/fingerprint still own the claim. */
    void complete(InvocationIdentity identity, RequestFingerprint fingerprint,
                  CapabilityOperationPort.OperationResult result);

    enum ClaimStatus { CLAIMED, COMPLETED, IN_PROGRESS, CONFLICT }

    record ClaimResult(ClaimStatus status, CapabilityOperationPort.OperationResult replayResult) {
        public ClaimResult {
            Objects.requireNonNull(status, "status");
            if ((status == ClaimStatus.COMPLETED) != (replayResult != null)) {
                throw new IllegalArgumentException("Only COMPLETED claims must contain a replay result");
            }
        }

        public static ClaimResult claimed() { return new ClaimResult(ClaimStatus.CLAIMED, null); }
        public static ClaimResult completed(CapabilityOperationPort.OperationResult result) {
            return new ClaimResult(ClaimStatus.COMPLETED, Objects.requireNonNull(result, "result"));
        }
        public static ClaimResult inProgress() { return new ClaimResult(ClaimStatus.IN_PROGRESS, null); }
        public static ClaimResult conflict() { return new ClaimResult(ClaimStatus.CONFLICT, null); }
    }
}
