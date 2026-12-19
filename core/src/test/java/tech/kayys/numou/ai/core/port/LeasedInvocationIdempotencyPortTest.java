package tech.kayys.numou.ai.core.port;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class LeasedInvocationIdempotencyPortTest {
    private final InvocationIdentity identity = new InvocationIdentity(
            "tenant-a", new CapabilityId("finance"), new OperationId("payment-post"), "idem-1");
    private final RequestFingerprint fingerprint = RequestFingerprint.fromCanonicalEnvelope(
            "canonical-request".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    @Test
    void leaseRequiresCompleteOwnershipProof() {
        assertThrows(IllegalArgumentException.class, () -> new LeasedInvocationIdempotencyPort.Lease(
                identity, fingerprint, "claim-1", 0, Instant.now(),
                LeasedInvocationIdempotencyPort.DispatchState.CLAIMED_NOT_DISPATCHED));
        assertThrows(IllegalArgumentException.class, () -> new LeasedInvocationIdempotencyPort.Lease(
                identity, fingerprint, " ", 1, Instant.now(),
                LeasedInvocationIdempotencyPort.DispatchState.CLAIMED_NOT_DISPATCHED));
    }

    @Test
    void acquisitionResultCannotMixLeaseAndReplayPayload() {
        var lease = new LeasedInvocationIdempotencyPort.Lease(identity, fingerprint, "claim-1", 1,
                Instant.now().plusSeconds(30),
                LeasedInvocationIdempotencyPort.DispatchState.CLAIMED_NOT_DISPATCHED);
        assertDoesNotThrow(() -> new LeasedInvocationIdempotencyPort.Acquisition(
                LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED, lease, null));
        assertThrows(IllegalArgumentException.class, () -> new LeasedInvocationIdempotencyPort.Acquisition(
                LeasedInvocationIdempotencyPort.AcquisitionStatus.IN_PROGRESS, lease, null));
        assertThrows(IllegalArgumentException.class, () -> new LeasedInvocationIdempotencyPort.Acquisition(
                LeasedInvocationIdempotencyPort.AcquisitionStatus.COMPLETED, null, null));
    }

    @Test
    void completedAcquisitionRequiresStoredResult() {
        var result = new CapabilityOperationPort.OperationResult("{\"posted\":true}");
        assertDoesNotThrow(() -> new LeasedInvocationIdempotencyPort.Acquisition(
                LeasedInvocationIdempotencyPort.AcquisitionStatus.COMPLETED, null, result));
    }
}
