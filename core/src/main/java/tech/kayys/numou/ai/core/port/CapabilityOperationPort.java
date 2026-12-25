package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.RequestContext;
import tech.kayys.numou.ai.core.invocation.InvocationControl;

/**
 * Typed effect boundary implemented by a Numou domain adapter.
 * The owning domain service remains responsible for validation and transactions.
 */
public interface CapabilityOperationPort {
    OperationResult read(OperationInvocation invocation);

    OperationResult propose(OperationInvocation invocation);

    OperationResult execute(OperationInvocation invocation);

    /**
     * Invocation metadata passed to the owning domain adapter. For READ operations
     * identity, fingerprint, and fencing token are absent; mutating operations
     * carry identity and fingerprint. The lease-aware dispatcher also supplies a
     * positive fencing token. Zero means the legacy non-leased path and must not
     * be treated as production-safe. The adapter must enforce identity and the
     * fencing generation in the owning domain transaction; neither grants permission.
     */
    record OperationInvocation(RequestContext context, CapabilityId capabilityId,
                               OperationDescriptor operation, String inputJson,
                               InvocationControl control, InvocationIdentity identity,
                               RequestFingerprint fingerprint, long fencingToken) {
        public OperationInvocation {
            if ((identity == null) != (fingerprint == null)) {
                throw new IllegalArgumentException("identity and fingerprint must be supplied together");
            }
            if (fencingToken < 0) {
                throw new IllegalArgumentException("fencingToken must not be negative");
            }
            if (fencingToken > 0 && identity == null) {
                throw new IllegalArgumentException("a fencing token requires invocation identity");
            }
            if (identity != null && (!identity.capabilityId().equals(capabilityId)
                    || !identity.operationId().equals(operation.operationId()))) {
                throw new IllegalArgumentException("identity does not match the operation");
            }
        }

        public OperationInvocation(RequestContext context, CapabilityId capabilityId,
                                  OperationDescriptor operation, String inputJson,
                                  InvocationControl control, InvocationIdentity identity,
                                  RequestFingerprint fingerprint) {
            this(context, capabilityId, operation, inputJson, control, identity, fingerprint, 0);
        }

        public OperationInvocation(RequestContext context, CapabilityId capabilityId,
                                  OperationDescriptor operation, String inputJson,
                                  InvocationControl control) {
            this(context, capabilityId, operation, inputJson, control, null, null, 0);
        }

        public OperationInvocation(RequestContext context, CapabilityId capabilityId,
                                  OperationDescriptor operation, String inputJson) {
            this(context, capabilityId, operation, inputJson, InvocationControl.defaultControl(), null, null, 0);
        }

        /** Returns a copy bound to the durable lease generation before domain dispatch. */
        public OperationInvocation withFencingToken(long token) {
            if (identity == null || fingerprint == null || token <= 0) {
                throw new IllegalArgumentException("A positive fencing token requires a mutating invocation");
            }
            return new OperationInvocation(context, capabilityId, operation, inputJson, control,
                    identity, fingerprint, token);
        }
    }

    record OperationResult(String outputJson) {
        public OperationResult {
            if (outputJson == null || outputJson.isBlank()) {
                throw new IllegalArgumentException("outputJson must not be blank");
            }
        }
    }
}
