package tech.kayys.numou.ai.core.invocation;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;
import tech.kayys.numou.ai.core.port.*;
import tech.kayys.numou.ai.core.audit.InvocationAuditEvent;
import tech.kayys.numou.ai.core.registry.InMemoryCapabilityRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LeasedCapabilityInvocationServiceTest {
    private final CapabilityId capability = new CapabilityId("finance");
    private final OperationId operation = new OperationId("payment-post");
    private final RequestContext context = new RequestContext(
            "numou-api", Optional.of("user-42"), "tenant-a", "corr-lease",
            Optional.of("lease-key"), "1");

    @Test
    void serviceUsesLeasePortAndReplaysWithoutSecondDomainDispatch() {
        var store = new FakeLeaseStore();
        var calls = new AtomicInteger();
        var observedFence = new java.util.concurrent.atomic.AtomicLong();
        var observedIdentity = new java.util.concurrent.atomic.AtomicReference<InvocationIdentity>();
        var observedFingerprint = new java.util.concurrent.atomic.AtomicReference<RequestFingerprint>();
        CapabilityOperationPort adapter = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation i) { throw new AssertionError(); }
            public OperationResult propose(OperationInvocation i) { calls.incrementAndGet(); observedFence.set(i.fencingToken()); observedIdentity.set(i.identity()); observedFingerprint.set(i.fingerprint()); return new OperationResult("{\"posted\":true}"); }
            public OperationResult execute(OperationInvocation i) { calls.incrementAndGet(); observedFence.set(i.fencingToken()); observedIdentity.set(i.identity()); observedFingerprint.set(i.fingerprint()); return new OperationResult("{\"posted\":true}"); }
        };
        var service = service(store, adapter);

        var first = service.invoke(command(), context);
        var replay = service.invoke(command(), context);

        assertEquals(first, replay);
        assertEquals(1, calls.get());
        assertEquals(2, store.acquireCalls.get(), "both initial invocation and replay consult the lease store");
        assertEquals(1, store.dispatchStarted.get());
        assertEquals(1, store.completed.get());
        assertEquals(0, store.unknown.get());
        assertEquals(1, observedFence.get(), "domain adapter receives the lease fencing generation");
        assertNotNull(observedIdentity.get(), "domain adapter receives the tenant-scoped idempotency identity");
        assertNotNull(observedFingerprint.get(), "domain adapter receives the canonical request fingerprint");
    }

    @Test
    void unresolvedLeasePreventsRedispatch() {
        var store = new FakeLeaseStore();
        store.forceRecoveryRequired = true;
        var calls = new AtomicInteger();
        var service = service(store, operations(calls));

        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void failureAfterDispatchMarkerIsRecordedAsUnknown() {
        var store = new FakeLeaseStore();
        var adapter = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation i) { throw new AssertionError(); }
            public OperationResult propose(OperationInvocation i) { throw new IllegalStateException("uncertain"); }
            public OperationResult execute(OperationInvocation i) { throw new IllegalStateException("uncertain"); }
        };
        var service = service(store, adapter);

        assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context));
        assertEquals(1, store.dispatchStarted.get());
        assertEquals(1, store.unknown.get());
        assertEquals(0, store.completed.get());
    }

    @Test
    void acquisitionDecisionIsAuditedBeforeDomainDispatch() {
        var store = new FakeLeaseStore();
        var calls = new AtomicInteger();
        var events = new java.util.ArrayList<InvocationAuditEvent>();
        var service = service(store, operations(calls), events::add);

        service.invoke(command(), context);

        assertEquals(1, calls.get());
        var claimEvent = events.stream()
                .filter(e -> e.stage() == InvocationAuditEvent.Stage.IDEMPOTENCY
                        && e.outcome() == InvocationAuditEvent.Outcome.CLAIMED)
                .findFirst().orElseThrow();
        assertEquals(InvocationAuditEvent.Stage.IDEMPOTENCY, claimEvent.stage());
        assertTrue(events.stream().anyMatch(e -> e.stage() == InvocationAuditEvent.Stage.DISPATCH
                && e.outcome() == InvocationAuditEvent.Outcome.COMPLETED));
    }

    @Test
    void acquisitionAuditFailureBlocksDomainDispatchAndLeavesClaimPreDispatch() {
        var store = new FakeLeaseStore();
        var calls = new AtomicInteger();
        var service = service(store, operations(calls), event -> {
            if (event.stage() == InvocationAuditEvent.Stage.IDEMPOTENCY
                    && event.outcome() == InvocationAuditEvent.Outcome.CLAIMED) {
                throw new IllegalStateException("audit unavailable");
            }
        });

        assertEquals(CapabilityInvocationException.Code.AUDIT_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
        assertEquals(0, store.dispatchStarted.get());
        assertEquals(0, store.unknown.get());
    }

    private CapabilityInvocationService service(LeasedInvocationIdempotencyPort store,
                                                 CapabilityOperationPort adapter) {
        return service(store, adapter, event -> { });
    }

    private CapabilityInvocationService service(LeasedInvocationIdempotencyPort store,
                                                 CapabilityOperationPort adapter,
                                                 InvocationAuditPort audit) {
        var registry = new InMemoryCapabilityRegistry();
        var descriptor = new OperationDescriptor(operation, OperationKind.EXECUTE,
                "finance.payment.input", "1.0.0", "finance.payment.output", "1.0.0",
                Set.of("finance.payment.post"), RiskClass.LOW, null);
        registry.register(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"),
                "finance", List.of(), List.of(descriptor)), true);
        return new CapabilityInvocationService(registry,
                (ctx, cap, op) -> CapabilityAuthorizationPort.AuthorizationDecision.allow(),
                (ctx, manifest, op, fingerprint) -> CapabilityApprovalPort.ApprovalDecision.APPROVED,
                adapter,
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                (manifest, op, json) -> RequestFingerprint.fromCanonicalEnvelope(
                        (manifest.capabilityId().value() + "|" + manifest.version() + "|"
                                + op.operationId().value() + "|" + json).getBytes(StandardCharsets.UTF_8)),
                store, audit);
    }

    private CapabilityOperationPort operations(AtomicInteger calls) {
        return new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation i) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult propose(OperationInvocation i) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult execute(OperationInvocation i) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
        };
    }

    private CapabilityInvocationService.InvocationCommand command() {
        return new CapabilityInvocationService.InvocationCommand(capability, operation, "{\"amount\":100}");
    }

    private static final class FakeLeaseStore implements LeasedInvocationIdempotencyPort {
        private final AtomicInteger acquireCalls = new AtomicInteger();
        private final AtomicInteger dispatchStarted = new AtomicInteger();
        private final AtomicInteger completed = new AtomicInteger();
        private final AtomicInteger unknown = new AtomicInteger();
        private Lease lease;
        private CapabilityOperationPort.OperationResult result;
        private boolean forceRecoveryRequired;

        public synchronized Acquisition acquire(InvocationIdentity identity, RequestFingerprint fingerprint,
                                                Duration duration, Instant now) {
            acquireCalls.incrementAndGet();
            if (forceRecoveryRequired) return new Acquisition(AcquisitionStatus.RECOVERY_REQUIRED, null, null);
            if (result != null) return new Acquisition(AcquisitionStatus.COMPLETED, null, result);
            if (lease != null) return new Acquisition(AcquisitionStatus.IN_PROGRESS, null, null);
            lease = new Lease(identity, fingerprint, "claim-1", 1, now.plus(duration),
                    DispatchState.CLAIMED_NOT_DISPATCHED);
            return new Acquisition(AcquisitionStatus.ACQUIRED, lease, null);
        }

        public synchronized Lease renew(Lease current, Duration duration, Instant now) {
            assertOwner(current);
            lease = new Lease(current.identity(), current.fingerprint(), current.claimId(),
                    current.fencingToken(), now.plus(duration), current.dispatchState());
            return lease;
        }

        public synchronized Lease markDispatchStarted(Lease current, Instant now) {
            assertOwner(current);
            dispatchStarted.incrementAndGet();
            lease = new Lease(current.identity(), current.fingerprint(), current.claimId(),
                    current.fencingToken(), current.expiresAt(), DispatchState.DISPATCH_STARTED);
            return lease;
        }

        public synchronized void markOutcomeUnknown(Lease current, Instant now) {
            assertOwner(current);
            unknown.incrementAndGet();
            lease = new Lease(current.identity(), current.fingerprint(), current.claimId(),
                    current.fencingToken(), current.expiresAt(), DispatchState.OUTCOME_UNKNOWN);
        }

        public synchronized void complete(Lease current, CapabilityOperationPort.OperationResult value, Instant now) {
            assertOwner(current);
            result = value;
            completed.incrementAndGet();
        }

        private void assertOwner(Lease current) {
            if (lease == null || !lease.equals(current)) throw new IllegalStateException("stale lease");
        }
    }
}
