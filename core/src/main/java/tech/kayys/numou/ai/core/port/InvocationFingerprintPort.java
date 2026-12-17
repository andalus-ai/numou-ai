package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityManifest;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.RequestFingerprint;

/**
 * Produces a digest from a deterministic canonical envelope for a validated
 * invocation. Implementations must include capability/operation and schema
 * contract versions; raw, non-canonical JSON bytes are not sufficient.
 */
@FunctionalInterface
public interface InvocationFingerprintPort {
    RequestFingerprint fingerprint(CapabilityManifest capability,
                                   OperationDescriptor operation,
                                   String validatedInputJson);
}
