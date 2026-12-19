package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityId;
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

    record OperationInvocation(RequestContext context, CapabilityId capabilityId,
                               OperationDescriptor operation, String inputJson,
                               InvocationControl control) {
        public OperationInvocation(RequestContext context, CapabilityId capabilityId,
                                  OperationDescriptor operation, String inputJson) {
            this(context, capabilityId, operation, inputJson, InvocationControl.defaultControl());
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
