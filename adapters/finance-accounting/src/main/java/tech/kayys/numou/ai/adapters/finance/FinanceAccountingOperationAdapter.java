package tech.kayys.numou.ai.adapters.finance;

import tech.kayys.numou.ai.contracts.OperationKind;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;

import java.util.Objects;

/**
 * Optional Finance Accounting adapter. It deliberately contains no accounting
 * rules, persistence, authorization policy, or transaction implementation.
 */
public final class FinanceAccountingOperationAdapter implements CapabilityOperationPort {
    private final FinanceAccountingGateway gateway;

    public FinanceAccountingOperationAdapter(FinanceAccountingGateway gateway) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
    }

    @Override
    public OperationResult read(OperationInvocation invocation) {
        requireKind(invocation, OperationKind.READ);
        requireReadContext(invocation);
        return result(gateway.read(request(invocation)));
    }

    @Override
    public OperationResult propose(OperationInvocation invocation) {
        requireKind(invocation, OperationKind.PROPOSE);
        requireMutationContext(invocation);
        return result(gateway.propose(request(invocation)));
    }

    @Override
    public OperationResult execute(OperationInvocation invocation) {
        requireKind(invocation, OperationKind.EXECUTE);
        requireMutationContext(invocation);
        return result(gateway.execute(request(invocation)));
    }

    private static FinanceAccountingRequest request(OperationInvocation invocation) {
        Objects.requireNonNull(invocation, "invocation");
        return new FinanceAccountingRequest(invocation.context(), invocation);
    }

    private static void requireKind(OperationInvocation invocation, OperationKind expected) {
        Objects.requireNonNull(invocation, "invocation");
        if (invocation.operation().kind() != expected) {
            throw new IllegalArgumentException("Finance adapter expected " + expected + " operation");
        }
    }

    private static void requireReadContext(OperationInvocation invocation) {
        if (invocation.identity() != null || invocation.fingerprint() != null
                || invocation.fencingToken() != 0) {
            throw new IllegalArgumentException("READ operations must not carry mutation lease metadata");
        }
    }

    private static void requireMutationContext(OperationInvocation invocation) {
        if (invocation.identity() == null || invocation.fingerprint() == null
                || invocation.fencingToken() <= 0) {
            throw new IllegalStateException(
                    "Finance mutations require a leased identity, fingerprint, and positive fencing token");
        }
        if (!invocation.context().tenantId().equals(invocation.identity().tenantId())) {
            throw new IllegalArgumentException("Invocation tenant does not match the trusted request context");
        }
        if (invocation.context().idempotencyKey().isEmpty()
                || !invocation.context().idempotencyKey().get().equals(invocation.identity().idempotencyKey())) {
            throw new IllegalArgumentException("Invocation idempotency key does not match trusted request context");
        }
    }

    private static OperationResult result(String outputJson) {
        return new OperationResult(outputJson);
    }
}
