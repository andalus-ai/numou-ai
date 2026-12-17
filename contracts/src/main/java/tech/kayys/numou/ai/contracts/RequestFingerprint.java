package tech.kayys.numou.ai.contracts;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * SHA-256 digest of a canonical invocation envelope.
 *
 * The caller must canonicalize the validated request deterministically before
 * hashing. The envelope should include the capability/operation versions and
 * schema version as well as the canonical payload. Raw JSON must not be hashed
 * directly unless its canonical representation is guaranteed.
 */
public record RequestFingerprint(String sha256) {
    private static final Pattern FORMAT = Pattern.compile("[a-f0-9]{64}");

    public RequestFingerprint {
        Objects.requireNonNull(sha256, "sha256");
        sha256 = sha256.trim().toLowerCase(java.util.Locale.ROOT);
        if (!FORMAT.matcher(sha256).matches()) {
            throw new IllegalArgumentException("Fingerprint must be a 64-character SHA-256 hex digest");
        }
    }

    public static RequestFingerprint fromCanonicalEnvelope(byte[] canonicalEnvelope) {
        Objects.requireNonNull(canonicalEnvelope, "canonicalEnvelope");
        if (canonicalEnvelope.length == 0 || canonicalEnvelope.length > 1_000_000) {
            throw new IllegalArgumentException("Canonical envelope must contain 1..1000000 bytes");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonicalEnvelope);
            return new RequestFingerprint(HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
