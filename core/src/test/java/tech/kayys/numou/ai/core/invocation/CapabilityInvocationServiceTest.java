package tech.kayys.numou.ai.core.invocation;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;
import tech.kayys.numou.ai.core.port.*;
import tech.kayys.numou.ai.core.registry.InMemoryCapabilityRegistry;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CapabilityInvocationServiceTest {
    private final CapabilityId capability = new CapabilityId("finance");
    private final OperationId operationId = new OperationId("payment-post");
    private final RequestContext context = contextWithKey("idem-1");

    @Test
    void expiredDeadlineBlocksDispatchAndDoesNotClaimIdempotency() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(),
                operations(calls), new TestIdempotencyStore());
        var control = new InvocationControl(java.time.Instant.now().minusSeconds(1), CancellationSignal.NONE);

        var failure = assertThrows(CapabilityInvocationException.class,
                () -> service.invoke(command(), context, control));
        assertEquals(CapabilityInvocationException.Code.DEADLINE_EXCEEDED, failure.code());
        assertFalse(failure.retryable());
        assertEquals(0, calls.get());
    }

    @Test
    void cooperativeCancellationBlocksDispatch() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(),
                operations(calls), new TestIdempotencyStore());
        var control = new InvocationControl(java.time.Instant.now().plusSeconds(30), () -> true);

        var failure = assertThrows(CapabilityInvocationException.class,
                () -> service.invoke(command(), context, control));
        assertEquals(CapabilityInvocationException.Code.CANCELLED, failure.code());
        assertEquals(0, calls.get());
    }

    @Test
    void domainInfrastructureFailureMapsToSafeRetryableError() {
        CapabilityOperationPort failing = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { throw new AssertionError(); }
            public OperationResult propose(OperationInvocation invocation) { throw new AssertionError(); }
            public OperationResult execute(OperationInvocation invocation) {
                throw new DomainOperationException(DomainOperationException.Category.UNAVAILABLE,
                        true, new IllegalStateException("private infrastructure detail"));
            }
        };
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(),
                failing, new TestIdempotencyStore());

        var failure = assertThrows(CapabilityInvocationException.class,
                () -> service.invoke(command(), context));
        assertEquals(CapabilityInvocationException.Code.DOMAIN_UNAVAILABLE, failure.code());
        assertTrue(failure.retryable());
        assertFalse(failure.getMessage().contains("private infrastructure detail"));
    }

    @Test
    void domainRejectionIsPermanentAndNotRetryable() {
        CapabilityOperationPort failing = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { throw new AssertionError(); }
            public OperationResult propose(OperationInvocation invocation) { throw new AssertionError(); }
            public OperationResult execute(OperationInvocation invocation) {
                throw new DomainOperationException(DomainOperationException.Category.REJECTED,
                        false, new IllegalStateException("sensitive rejection detail"));
            }
        };
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(),
                failing, new TestIdempotencyStore());

        var failure = assertThrows(CapabilityInvocationException.class,
                () -> service.invoke(command(), context));
        assertEquals(CapabilityInvocationException.Code.DOMAIN_REJECTED, failure.code());
        assertFalse(failure.retryable());
        assertFalse(failure.getMessage().contains("sensitive rejection detail"));
    }

    @Test
    void auditRecordsDecisionAndDispatchWithoutPayloadOrIdempotencyKey() {
        java.util.List<tech.kayys.numou.ai.core.audit.InvocationAuditEvent> events =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        var service = new CapabilityInvocationService(registry(OperationKind.EXECUTE, RiskClass.LOW, null),
                (ctx, cap, op) -> allow(),
                (ctx, manifest, op, fingerprint) -> approved(),
                operations(new AtomicInteger()),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), new TestIdempotencyStore(), events::add);

        service.invoke(command(), context);

        assertTrue(events.stream().anyMatch(e -> e.stage()
                == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Stage.AUTHORIZATION
                && e.outcome() == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Outcome.ALLOWED));
        assertTrue(events.stream().anyMatch(e -> e.stage()
                == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Stage.IDEMPOTENCY
                && e.outcome() == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Outcome.CLAIMED));
        assertTrue(events.stream().anyMatch(e -> e.stage()
                == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Stage.DISPATCH
                && e.outcome() == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Outcome.COMPLETED));
        assertTrue(events.stream().allMatch(e -> e.tenantId().equals("tenant-a")));
        assertTrue(events.stream().allMatch(e -> e.correlationId().equals("corr-1")));
        assertTrue(events.stream().noneMatch(e -> e.toString().contains("amount")
                || e.toString().contains("idem-1")));
    }

    @Test
    void auditFailureBeforeDispatchFailsClosed() {
        AtomicInteger calls = new AtomicInteger();
        InvocationAuditPort unavailable = event -> {
            if (event.stage() == tech.kayys.numou.ai.core.audit.InvocationAuditEvent.Stage.DISPATCH) {
                throw new IllegalStateException("audit store offline");
            }
        };
        var service = new CapabilityInvocationService(registry(OperationKind.EXECUTE, RiskClass.LOW, null),
                (ctx, cap, op) -> allow(),
                (ctx, manifest, op, fingerprint) -> approved(),
                operations(calls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), new TestIdempotencyStore(), unavailable);
        assertEquals(CapabilityInvocationException.Code.AUDIT_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void readDoesNotRequireIdempotencyKey() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(OperationKind.READ, RiskClass.LOW, null, allow(), approved(), operations(calls),
                new TestIdempotencyStore());
        assertEquals("{\"ok\":true}", service.invoke(command(), contextWithKey(null)).outputJson());
        assertEquals(1, calls.get());
    }

    @Test
    void domainAdapterReceivesTrustedIdentityAndFingerprintForMutation() {
        java.util.concurrent.atomic.AtomicReference<CapabilityOperationPort.OperationInvocation> captured =
                new java.util.concurrent.atomic.AtomicReference<>();
        CapabilityOperationPort adapter = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { return new OperationResult("{\"ok\":true}"); }
            public OperationResult propose(OperationInvocation invocation) { captured.set(invocation); return new OperationResult("{\"ok\":true}"); }
            public OperationResult execute(OperationInvocation invocation) { captured.set(invocation); return new OperationResult("{\"ok\":true}"); }
        };
        var manifest = new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"), "finance",
                List.of(), List.of(descriptor(OperationKind.EXECUTE, RiskClass.LOW, null)));
        var expectedFingerprint = fingerprintPort().fingerprint(manifest,
                descriptor(OperationKind.EXECUTE, RiskClass.LOW, null), command().inputJson());
        service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), adapter,
                new TestIdempotencyStore()).invoke(command(), context);

        assertNotNull(captured.get());
        assertEquals(InvocationIdentity.from(context, capability, operationId), captured.get().identity());
        assertEquals(expectedFingerprint, captured.get().fingerprint());
    }

    @Test
    void mutatingOperationRequiresIdempotencyKey() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls),
                new TestIdempotencyStore());
        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_KEY_REQUIRED,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), contextWithKey(null))).code());
        assertEquals(0, calls.get());
    }

    @Test
    void completedRetryReplaysStoredResultWithoutSecondDispatch() {
        AtomicInteger calls = new AtomicInteger();
        var store = new TestIdempotencyStore();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls), store);

        var first = service.invoke(command(), context);
        var retry = service.invoke(command(), context);

        assertEquals(first, retry);
        assertEquals(1, calls.get());
    }

    @Test
    void sameKeyWithDifferentFingerprintIsConflict() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls),
                new TestIdempotencyStore());
        service.invoke(command(), context);

        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(new CapabilityInvocationService.InvocationCommand(capability, operationId, "{\"amount\":200}"), context)).code());
        assertEquals(1, calls.get());
    }

    @Test
    void reusingTenantKeyForDifferentOperationIsConflict() {
        AtomicInteger calls = new AtomicInteger();
        var store = new TestIdempotencyStore();
        var first = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls), store);
        first.invoke(command(), context);

        OperationId otherOperation = new OperationId("payment-refund");
        InMemoryCapabilityRegistry otherRegistry = new InMemoryCapabilityRegistry();
        OperationDescriptor otherDescriptor = new OperationDescriptor(otherOperation, OperationKind.EXECUTE,
                "finance.payment.input", "1.0.0", "finance.payment.output", "1.0.0",
                Set.of("finance.payment.refund"), RiskClass.LOW, null);
        otherRegistry.register(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"),
                "finance", List.of(), List.of(otherDescriptor)), true);
        var second = new CapabilityInvocationService(otherRegistry, (ctx, cap, op) -> allow(),
                (ctx, manifest, op, fingerprint) -> approved(), operations(calls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), store, auditPort());

        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT,
                assertThrows(CapabilityInvocationException.class,
                        () -> second.invoke(new CapabilityInvocationService.InvocationCommand(
                                capability, otherOperation, "{\"amount\":100}"), context)).code());
        assertEquals(1, calls.get());
    }

    @Test
    void inProgressDuplicateDoesNotDispatch() {
        AtomicInteger calls = new AtomicInteger();
        var store = new TestIdempotencyStore();
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls), store);
        var identity = InvocationIdentity.from(context, capability, operationId);
        var fingerprint = fingerprintPort().fingerprint(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"), "finance", List.of(), List.of(descriptor(OperationKind.EXECUTE, RiskClass.LOW, null))), descriptor(OperationKind.EXECUTE, RiskClass.LOW, null), command().inputJson());
        assertEquals(InvocationIdempotencyPort.ClaimStatus.CLAIMED, store.claim(identity, fingerprint).status());

        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void concurrentDuplicateHasOnlyOneDispatch() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch enteredDomain = new CountDownLatch(1);
        CountDownLatch releaseDomain = new CountDownLatch(1);
        CapabilityOperationPort blocking = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { return new OperationResult("{\"ok\":true}"); }
            public OperationResult propose(OperationInvocation invocation) { return execute(invocation); }
            public OperationResult execute(OperationInvocation invocation) {
                calls.incrementAndGet();
                enteredDomain.countDown();
                try {
                    if (!releaseDomain.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return new OperationResult("{\"ok\":true}");
            }
        };
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(),
                blocking, new TestIdempotencyStore());
        CompletableFuture<CapabilityOperationPort.OperationResult> first =
                CompletableFuture.supplyAsync(() -> service.invoke(command(), context));
        assertTrue(enteredDomain.await(5, TimeUnit.SECONDS));
        try {
            assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS,
                    assertThrows(CapabilityInvocationException.class,
                            () -> service.invoke(command(), context)).code());
        } finally {
            releaseDomain.countDown();
        }
        assertEquals("{\"ok\":true}", first.get(5, TimeUnit.SECONDS).outputJson());
        assertEquals(1, calls.get());
    }

    @Test
    void unavailableStoreFailsClosed() {
        AtomicInteger calls = new AtomicInteger();
        InvocationIdempotencyPort unavailable = new InvocationIdempotencyPort() {
            public ClaimResult claim(InvocationIdentity identity, RequestFingerprint fingerprint) {
                throw new IllegalStateException("offline");
            }
            public void complete(InvocationIdentity identity, RequestFingerprint fingerprint,
                                 CapabilityOperationPort.OperationResult result) { fail("must not complete"); }
        };
        var service = service(OperationKind.EXECUTE, RiskClass.LOW, null, allow(), approved(), operations(calls), unavailable);
        assertEquals(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void unauthorizedCallerDoesNotReachSchemaOrIdempotency() {
        AtomicInteger schemaCalls = new AtomicInteger();
        AtomicInteger claimCalls = new AtomicInteger();
        InvocationIdempotencyPort store = new TestIdempotencyStore() {
            @Override public synchronized ClaimResult claim(InvocationIdentity id, RequestFingerprint fp) {
                claimCalls.incrementAndGet();
                return super.claim(id, fp);
            }
        };
        var service = new CapabilityInvocationService(registry(OperationKind.EXECUTE, RiskClass.LOW, null),
                (ctx, cap, op) -> CapabilityAuthorizationPort.AuthorizationDecision.deny(),
                (ctx, manifest, op, fingerprint) -> CapabilityApprovalPort.ApprovalDecision.APPROVED,
                operations(new AtomicInteger()),
                (json, schema, version) -> { schemaCalls.incrementAndGet(); return InputSchemaValidationPort.ValidationResult.accepted(); },
                fingerprintPort(), store, auditPort());

        assertEquals(CapabilityInvocationException.Code.FORBIDDEN,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, schemaCalls.get());
        assertEquals(0, claimCalls.get());
    }

    @Test
    void invalidSchemaInputNeverClaimsIdempotencyKey() {
        AtomicInteger claimCalls = new AtomicInteger();
        InvocationIdempotencyPort store = new TestIdempotencyStore() {
            @Override public synchronized ClaimResult claim(InvocationIdentity id, RequestFingerprint fp) {
                claimCalls.incrementAndGet();
                return super.claim(id, fp);
            }
        };
        var service = new CapabilityInvocationService(registry(OperationKind.EXECUTE, RiskClass.LOW, null),
                (ctx, cap, op) -> allow(),
                (ctx, manifest, op, fingerprint) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND,
                operations(new AtomicInteger()),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.invalid("SCHEMA_MISMATCH"),
                fingerprintPort(), store, auditPort());
        assertEquals(CapabilityInvocationException.Code.INPUT_SCHEMA_INVALID,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, claimCalls.get());
    }

    @Test
    void approvalReceivesExactCapabilityVersionAndRequestFingerprint() {
        java.util.concurrent.atomic.AtomicReference<RequestFingerprint> approvedFingerprint =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<CapabilityManifest> approvedCapability =
                new java.util.concurrent.atomic.AtomicReference<>();
        var manifest = new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"),
                "finance", List.of(), List.of(descriptor(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval")));
        var service = new CapabilityInvocationService(
                registry(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval"),
                (ctx, cap, op) -> allow(),
                (ctx, cap, op, fingerprint) -> {
                    approvedCapability.set(cap);
                    approvedFingerprint.set(fingerprint);
                    return CapabilityApprovalPort.ApprovalDecision.APPROVED;
                },
                operations(new AtomicInteger()),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), new TestIdempotencyStore(), auditPort());

        service.invoke(command(), context);

        assertNotNull(approvedCapability.get());
        assertEquals(capability, approvedCapability.get().capabilityId());
        assertEquals(CapabilityVersion.parse("1.0.0"), approvedCapability.get().version());
        assertNotNull(approvedFingerprint.get());
        assertEquals(fingerprintPort().fingerprint(manifest, descriptor(OperationKind.EXECUTE,
                RiskClass.HIGH, "finance.approval"), command().inputJson()), approvedFingerprint.get());
    }

    @Test
    void expiredOrMismatchedApprovalBlocksDispatch() {
        AtomicInteger calls = new AtomicInteger();
        var service = new CapabilityInvocationService(registry(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval"),
                (ctx, cap, op) -> allow(),
                (ctx, manifest, op, fingerprint) -> CapabilityApprovalPort.ApprovalDecision.BINDING_MISMATCH,
                operations(calls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), new TestIdempotencyStore(), auditPort());

        assertEquals(CapabilityInvocationException.Code.APPROVAL_BINDING_MISMATCH,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void expiredAndConsumedApprovalsHaveDistinctFailures() {
        for (var outcome : List.of(CapabilityApprovalPort.ApprovalDecision.EXPIRED,
                CapabilityApprovalPort.ApprovalDecision.ALREADY_CONSUMED)) {
            var service = new CapabilityInvocationService(
                    registry(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval"),
                    (ctx, cap, op) -> allow(),
                    (ctx, manifest, op, fingerprint) -> outcome,
                    operations(new AtomicInteger()),
                    (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                    fingerprintPort(), new TestIdempotencyStore(), auditPort());
            var expected = outcome == CapabilityApprovalPort.ApprovalDecision.EXPIRED
                    ? CapabilityInvocationException.Code.APPROVAL_EXPIRED
                    : CapabilityInvocationException.Code.APPROVAL_ALREADY_CONSUMED;
            assertEquals(expected, assertThrows(CapabilityInvocationException.class,
                    () -> service.invoke(command(), context)).code());
        }
    }

    @Test
    void highRiskOperationRequiresApprovalBeforeClaimAndDispatch() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger claims = new AtomicInteger();
        InvocationIdempotencyPort store = new TestIdempotencyStore() {
            @Override public synchronized ClaimResult claim(InvocationIdentity identity, RequestFingerprint fp) {
                claims.incrementAndGet();
                return super.claim(identity, fp);
            }
        };
        var service = service(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval", allow(),
                CapabilityApprovalPort.ApprovalDecision.PENDING, operations(calls), store);
        assertEquals(CapabilityInvocationException.Code.APPROVAL_REQUIRED,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
        assertEquals(0, claims.get());
    }

    private CapabilityInvocationService service(OperationKind kind, RiskClass risk, String approvalRef,
            CapabilityAuthorizationPort.AuthorizationDecision auth, CapabilityApprovalPort.ApprovalDecision approval,
            CapabilityOperationPort operations, InvocationIdempotencyPort store) {
        return new CapabilityInvocationService(registry(kind, risk, approvalRef), (ctx, cap, op) -> auth,
                (ctx, manifest, op, fingerprint) -> approval, operations,
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted(),
                fingerprintPort(), store, auditPort());
    }

    private InMemoryCapabilityRegistry registry(OperationKind kind, RiskClass risk, String approvalRef) {
        var registry = new InMemoryCapabilityRegistry();
        registry.register(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"), "finance",
                List.of(), List.of(descriptor(kind, risk, approvalRef))), true);
        return registry;
    }

    private OperationDescriptor descriptor(OperationKind kind, RiskClass risk, String approvalRef) {
        return new OperationDescriptor(operationId, kind, "finance.payment.input", "1.0.0",
                "finance.payment.output", "1.0.0", Set.of("finance.payment.post"), risk, approvalRef);
    }

    private InvocationAuditPort auditPort() {
        return event -> { };
    }

    private InvocationFingerprintPort fingerprintPort() {
        return (manifest, operation, json) -> RequestFingerprint.fromCanonicalEnvelope(
                (manifest.capabilityId().value() + "|" + manifest.version() + "|"
                        + operation.operationId().value() + "|" + operation.kind() + "|"
                        + operation.inputSchemaId() + "|" + operation.inputSchemaVersion() + "|"
                        + operation.outputSchemaId() + "|" + operation.outputSchemaVersion() + "|" + json)
                        .getBytes(StandardCharsets.UTF_8));
    }

    private CapabilityAuthorizationPort.AuthorizationDecision allow() {
        return CapabilityAuthorizationPort.AuthorizationDecision.allow();
    }

    private CapabilityApprovalPort.ApprovalDecision approved() {
        return CapabilityApprovalPort.ApprovalDecision.APPROVED;
    }

    private CapabilityOperationPort operations(AtomicInteger calls) {
        return new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult propose(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult execute(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
        };
    }

    private CapabilityInvocationService.InvocationCommand command() {
        return new CapabilityInvocationService.InvocationCommand(capability, operationId, "{\"amount\":100}");
    }

    private RequestContext contextWithKey(String key) {
        return new RequestContext("numou-api", Optional.of("user-42"), "tenant-a", "corr-1",
                Optional.ofNullable(key), "1");
    }

    private static class TestIdempotencyStore implements InvocationIdempotencyPort {
        private final Map<TenantKey, Entry> entries = new HashMap<>();

        @Override
        public synchronized ClaimResult claim(InvocationIdentity identity, RequestFingerprint fingerprint) {
            TenantKey key = new TenantKey(identity.tenantId(), identity.idempotencyKey());
            Entry existing = entries.get(key);
            if (existing == null) {
                entries.put(key, new Entry(identity, fingerprint));
                return ClaimResult.claimed();
            }
            if (!existing.identity.equals(identity) || !existing.fingerprint.equals(fingerprint)) return ClaimResult.conflict();
            if (existing.result != null) return ClaimResult.completed(existing.result);
            return ClaimResult.inProgress();
        }

        @Override
        public synchronized void complete(InvocationIdentity identity, RequestFingerprint fingerprint,
                                          CapabilityOperationPort.OperationResult result) {
            Entry entry = entries.get(new TenantKey(identity.tenantId(), identity.idempotencyKey()));
            if (entry == null || !entry.identity.equals(identity) || !entry.fingerprint.equals(fingerprint) || entry.result != null) {
                throw new IllegalStateException("claim ownership lost");
            }
            entry.result = result;
        }

        private record TenantKey(String tenantId, String idempotencyKey) { }

        private static final class Entry {
            private final InvocationIdentity identity;
            private final RequestFingerprint fingerprint;
            private CapabilityOperationPort.OperationResult result;
            private Entry(InvocationIdentity identity, RequestFingerprint fingerprint) {
                this.identity = identity;
                this.fingerprint = fingerprint;
            }
        }
    }
}
