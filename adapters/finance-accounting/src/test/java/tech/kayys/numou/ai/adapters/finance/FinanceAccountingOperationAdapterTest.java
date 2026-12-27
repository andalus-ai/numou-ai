package tech.kayys.numou.ai.adapters.finance;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;
import tech.kayys.numou.ai.core.invocation.InvocationControl;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FinanceAccountingOperationAdapterTest {
    private static final CapabilityId CAPABILITY = new CapabilityId("finance.accounting");
    private static final OperationId OPERATION = new OperationId("journal.post");

    @Test
    void readForwardsTrustedContextWithoutMutationMetadata() {
        AtomicInteger calls = new AtomicInteger();
        FinanceAccountingOperationAdapter adapter = new FinanceAccountingOperationAdapter(
                new FinanceAccountingGateway() {
                    public String read(FinanceAccountingRequest request) {
                        calls.incrementAndGet();
                        assertEquals("tenant-a", request.context().tenantId());
                        assertNull(request.identity());
                        assertEquals(0, request.fencingToken());
                        return "{\"status\":\"ok\"}";
                    }
                    public String propose(FinanceAccountingRequest request) { fail("unexpected propose"); return ""; }
                    public String execute(FinanceAccountingRequest request) { fail("unexpected execute"); return ""; }
                });

        var result = adapter.read(invocation(OperationKind.READ, trustedContext(), null, null, 0));
        assertEquals("{\"status\":\"ok\"}", result.outputJson());
        assertEquals(1, calls.get());
    }

    @Test
    void mutationRequiresPositiveFenceAndMatchingTenantAndKey() {
        var adapter = new FinanceAccountingOperationAdapter(new NoopGateway());
        var context = trustedContext();
        var identity = InvocationIdentity.from(context, CAPABILITY, OPERATION);
        var fingerprint = RequestFingerprint.fromCanonicalEnvelope("canonical".getBytes());

        assertThrows(IllegalStateException.class,
                () -> adapter.execute(invocation(OperationKind.EXECUTE, context, identity, fingerprint, 0)));
        var wrongTenant = new RequestContext("svc", Optional.empty(), "tenant-b", "corr",
                Optional.of("idem-1"), "1");
        assertThrows(IllegalArgumentException.class,
                () -> adapter.execute(invocation(OperationKind.EXECUTE, wrongTenant, identity, fingerprint, 9)));
    }

    @Test
    void executeForwardsIdentityFingerprintAndFence() {
        var context = trustedContext();
        var identity = InvocationIdentity.from(context, CAPABILITY, OPERATION);
        var fingerprint = RequestFingerprint.fromCanonicalEnvelope("canonical".getBytes());
        var adapter = new FinanceAccountingOperationAdapter(new FinanceAccountingGateway() {
            public String read(FinanceAccountingRequest request) { fail("unexpected read"); return ""; }
            public String propose(FinanceAccountingRequest request) { fail("unexpected propose"); return ""; }
            public String execute(FinanceAccountingRequest request) {
                assertEquals(identity, request.identity());
                assertEquals(fingerprint, request.fingerprint());
                assertEquals(12, request.fencingToken());
                return "{\"journalId\":\"j-1\"}";
            }
        });

        assertEquals("{\"journalId\":\"j-1\"}",
                adapter.execute(invocation(OperationKind.EXECUTE, context, identity, fingerprint, 12)).outputJson());
    }

    @Test
    void rejectsOperationKindMismatchAndEmptyDomainResult() {
        var adapter = new FinanceAccountingOperationAdapter(new NoopGateway());
        assertThrows(IllegalArgumentException.class,
                () -> adapter.read(invocation(OperationKind.EXECUTE, trustedContext(), null, null, 0)));
        var empty = new FinanceAccountingOperationAdapter(new FinanceAccountingGateway() {
            public String read(FinanceAccountingRequest request) { return " "; }
            public String propose(FinanceAccountingRequest request) { return " "; }
            public String execute(FinanceAccountingRequest request) { return " "; }
        });
        assertThrows(IllegalArgumentException.class,
                () -> empty.read(invocation(OperationKind.READ, trustedContext(), null, null, 0)));
    }

    private static RequestContext trustedContext() {
        return new RequestContext("svc", Optional.of("user-1"), "tenant-a", "corr-1",
                Optional.of("idem-1"), "1");
    }

    private static CapabilityOperationPort.OperationInvocation invocation(
            OperationKind kind, RequestContext context, InvocationIdentity identity,
            RequestFingerprint fingerprint, long fence) {
        var descriptor = new OperationDescriptor(OPERATION, kind, "input", "1", "output", "1",
                Set.of("finance.journal.post"), RiskClass.LOW, null);
        return new CapabilityOperationPort.OperationInvocation(context, CAPABILITY, descriptor,
                "{}", InvocationControl.defaultControl(), identity, fingerprint, fence);
    }

    private static final class NoopGateway implements FinanceAccountingGateway {
        public String read(FinanceAccountingRequest request) { return "{\"ok\":true}"; }
        public String propose(FinanceAccountingRequest request) { return "{\"ok\":true}"; }
        public String execute(FinanceAccountingRequest request) { return "{\"ok\":true}"; }
    }
}
