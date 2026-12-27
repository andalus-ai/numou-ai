package tech.kayys.numou.ai.adapters.finance;

import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestContext;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.core.invocation.InvocationControl;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;

import java.util.Objects;

/** Immutable trusted metadata envelope passed to the Finance-owned gateway. */
public record FinanceAccountingRequest(
        RequestContext context,
        CapabilityOperationPort.OperationInvocation invocation) {

    public FinanceAccountingRequest {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(invocation, "invocation");
        if (invocation.context() != context && !invocation.context().equals(context)) {
            throw new IllegalArgumentException("Request context does not match the invocation context");
        }
    }

    public InvocationIdentity identity() {
        return invocation.identity();
    }

    public RequestFingerprint fingerprint() {
        return invocation.fingerprint();
    }

    public long fencingToken() {
        return invocation.fencingToken();
    }

    public InvocationControl control() {
        return invocation.control();
    }
}
