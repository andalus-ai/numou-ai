package tech.kayys.numou.ai.adapters.finance;

/**
 * Port implemented by the Finance-owned integration layer.
 *
 * <p>Implementations must call Finance public application APIs only. They must
 * resolve authenticated tenant/company/ledger scope from Finance's trusted
 * execution context, re-authorize every operation, and enforce mutation
 * identity, fingerprint, fencing, and outbox semantics in Finance's own
 * transaction. This interface does not grant authority or implement those
 * guarantees itself.</p>
 */
public interface FinanceAccountingGateway {
    String read(FinanceAccountingRequest request);

    String propose(FinanceAccountingRequest request);

    String execute(FinanceAccountingRequest request);
}
