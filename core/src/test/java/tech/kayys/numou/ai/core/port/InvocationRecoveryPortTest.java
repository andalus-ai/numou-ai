package tech.kayys.numou.ai.core.port;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class InvocationRecoveryPortTest {
    private final InvocationIdentity identity = new InvocationIdentity(
            "tenant-a", new CapabilityId("finance"), new OperationId("payment-post"), "idem-1");
    private final RequestFingerprint fingerprint = RequestFingerprint.fromCanonicalEnvelope(
            "{\"capability\":\"finance\",\"operation\":\"payment-post\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    @Test
    void candidateRequiresPositiveFencingTokenAndClaimIdentity() {
        assertThrows(IllegalArgumentException.class, () -> new InvocationRecoveryPort.RecoveryCandidate(
                identity, fingerprint, "claim-1", 0, Instant.now(),
                InvocationRecoveryPort.DispatchState.DISPATCH_STARTED));
        assertThrows(IllegalArgumentException.class, () -> new InvocationRecoveryPort.RecoveryCandidate(
                identity, fingerprint, " ", 1, Instant.now(),
                InvocationRecoveryPort.DispatchState.DISPATCH_STARTED));
    }

    @Test
    void onlyCommittedOutcomeCarriesReplayResult() {
        var result = new CapabilityOperationPort.OperationResult("{\"ok\":true}");
        assertEquals(InvocationRecoveryPort.AuthoritativeOutcome.Status.COMMITTED,
                InvocationRecoveryPort.AuthoritativeOutcome.committed(result).status());
        assertThrows(IllegalArgumentException.class, () ->
                new InvocationRecoveryPort.AuthoritativeOutcome(
                        InvocationRecoveryPort.AuthoritativeOutcome.Status.COMMITTED, null));
        assertThrows(IllegalArgumentException.class, () ->
                new InvocationRecoveryPort.AuthoritativeOutcome(
                        InvocationRecoveryPort.AuthoritativeOutcome.Status.UNKNOWN, result));
    }

    @Test
    void unknownOutcomeDoesNotImplyRetry() {
        var outcome = InvocationRecoveryPort.AuthoritativeOutcome.unknown();
        assertEquals(InvocationRecoveryPort.AuthoritativeOutcome.Status.UNKNOWN, outcome.status());
        assertNotEquals(InvocationRecoveryPort.RecoveryDecision.RETRY_PERMITTED,
                InvocationRecoveryPort.RecoveryDecision.MANUAL_REVIEW_REQUIRED);
    }
}
