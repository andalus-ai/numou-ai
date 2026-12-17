package tech.kayys.numou.ai.contracts;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestFingerprintTest {
    @Test
    void hashesCanonicalEnvelopeDeterministically() {
        byte[] envelope = "version=1;payload={amount:100}".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        assertEquals(RequestFingerprint.fromCanonicalEnvelope(envelope),
                RequestFingerprint.fromCanonicalEnvelope(envelope));
    }

    @Test
    void differentCanonicalEnvelopesProduceDifferentFingerprints() {
        var first = RequestFingerprint.fromCanonicalEnvelope("amount=100".getBytes());
        var second = RequestFingerprint.fromCanonicalEnvelope("amount=101".getBytes());

        assertNotEquals(first, second);
    }

    @Test
    void rejectsMalformedDigest() {
        assertThrows(IllegalArgumentException.class, () -> new RequestFingerprint("not-a-digest"));
    }

    @Test
    void rejectsEmptyEnvelope() {
        assertThrows(IllegalArgumentException.class,
                () -> RequestFingerprint.fromCanonicalEnvelope(new byte[0]));
    }
}
