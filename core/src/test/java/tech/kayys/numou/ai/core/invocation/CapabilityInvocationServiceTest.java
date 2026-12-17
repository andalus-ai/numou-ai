package tech.kayys.numou.ai.core.invocation;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;
import tech.kayys.numou.ai.core.port.*;
import tech.kayys.numou.ai.core.registry.InMemoryCapabilityRegistry;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CapabilityInvocationServiceTest {
    private final CapabilityId capability = new CapabilityId("finance");
    private final OperationId operationId = new OperationId("payment-post");
    private final RequestContext context = new RequestContext("numou-api", Optional.of("user-42"),
            "tenant-a", "corr-1", Optional.of("idem-1"), "1");

    @Test
    void deniesBeforeCallingDomainOperation() {
        AtomicInteger calls = new AtomicInteger();
        CapabilityOperationPort operations = operations(calls);
        CapabilityInvocationService service = service(OperationKind.EXECUTE, RiskClass.LOW, null,
                CapabilityAuthorizationPort.AuthorizationDecision.deny(), CapabilityApprovalPort.ApprovalDecision.APPROVED,
                operations);
        assertEquals(CapabilityInvocationException.Code.FORBIDDEN,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void requiresApprovalBeforeHighRiskExecution() {
        AtomicInteger calls = new AtomicInteger();
        CapabilityInvocationService service = service(OperationKind.EXECUTE, RiskClass.CRITICAL, "finance.approval",
                CapabilityAuthorizationPort.AuthorizationDecision.allow(), CapabilityApprovalPort.ApprovalDecision.PENDING,
                operations(calls));
        assertEquals(CapabilityInvocationException.Code.APPROVAL_REQUIRED,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void executesHighRiskOperationOnlyAfterApproval() {
        AtomicInteger calls = new AtomicInteger();
        CapabilityInvocationService service = service(OperationKind.EXECUTE, RiskClass.HIGH, "finance.approval",
                CapabilityAuthorizationPort.AuthorizationDecision.allow(), CapabilityApprovalPort.ApprovalDecision.APPROVED,
                operations(calls));
        assertEquals("{\"ok\":true}", service.invoke(command(), context).outputJson());
        assertEquals(1, calls.get());
    }

    @Test
    void dispatchesReadAndProposalToSeparateMethods() {
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger proposals = new AtomicInteger();
        CapabilityOperationPort operations = new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { reads.incrementAndGet(); return new OperationResult("{\"read\":true}"); }
            public OperationResult propose(OperationInvocation invocation) { proposals.incrementAndGet(); return new OperationResult("{\"proposal\":true}"); }
            public OperationResult execute(OperationInvocation invocation) { fail("execute must not be called"); return null; }
        };
        service(OperationKind.READ, RiskClass.LOW, null, CapabilityAuthorizationPort.AuthorizationDecision.allow(),
                CapabilityApprovalPort.ApprovalDecision.NOT_FOUND, operations).invoke(command(), context);
        service(OperationKind.PROPOSE, RiskClass.MEDIUM, null, CapabilityAuthorizationPort.AuthorizationDecision.allow(),
                CapabilityApprovalPort.ApprovalDecision.NOT_FOUND, operations).invoke(command(), context);
        assertEquals(1, reads.get());
        assertEquals(1, proposals.get());
    }

    @Test
    void missingContextFailsClosed() {
        CapabilityInvocationService service = service(OperationKind.READ, RiskClass.LOW, null,
                CapabilityAuthorizationPort.AuthorizationDecision.allow(), CapabilityApprovalPort.ApprovalDecision.NOT_FOUND,
                operations(new AtomicInteger()));
        assertEquals(CapabilityInvocationException.Code.UNAUTHENTICATED_CONTEXT,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), null)).code());
    }

    @Test
    void approvalServiceFailureFailsClosed() {
        AtomicInteger calls = new AtomicInteger();
        CapabilityApprovalPort failingApprovals = (ctx, cap, op) -> { throw new IllegalStateException("offline"); };
        CapabilityInvocationService service = service(OperationKind.EXECUTE, RiskClass.CRITICAL, "approval",
                CapabilityAuthorizationPort.AuthorizationDecision.allow(), CapabilityApprovalPort.ApprovalDecision.APPROVED,
                failingApprovals, operations(calls));
        assertEquals(CapabilityInvocationException.Code.APPROVAL_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }


    @Test
    void rejectedApprovalBlocksExecution() {
        AtomicInteger calls = new AtomicInteger();
        CapabilityInvocationService service = service(OperationKind.EXECUTE, RiskClass.HIGH, "approval",
                CapabilityAuthorizationPort.AuthorizationDecision.allow(), CapabilityApprovalPort.ApprovalDecision.REJECTED,
                operations(calls));
        assertEquals(CapabilityInvocationException.Code.APPROVAL_REJECTED,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void authorizationProviderFailureBlocksExecution() {
        AtomicInteger calls = new AtomicInteger();
        InMemoryCapabilityRegistry registry = registry(OperationKind.READ, RiskClass.LOW, null);
        CapabilityInvocationService service = new CapabilityInvocationService(registry,
                (ctx, cap, op) -> { throw new IllegalStateException("unavailable"); },
                (ctx, cap, op) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND, operations(calls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.accepted());
        assertEquals(CapabilityInvocationException.Code.AUTHORIZATION_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }

    @Test
    void disabledCapabilityCannotBeInvoked() {
        AtomicInteger calls = new AtomicInteger();
        InMemoryCapabilityRegistry registry = registry(OperationKind.READ, RiskClass.LOW, null);
        registry.setEnabled(capability, false);
        CapabilityInvocationService service = new CapabilityInvocationService(registry,
                (ctx, cap, op) -> CapabilityAuthorizationPort.AuthorizationDecision.allow(),
                (ctx, cap, op) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND, operations(calls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.valid());
        assertEquals(CapabilityInvocationException.Code.CAPABILITY_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class,
                        () -> service.invoke(command(), context)).code());
        assertEquals(0, calls.get());
    }


    @Test
    void invalidInputIsRejectedAfterAuthorizationBeforeDispatch() {
        AtomicInteger authorizationCalls = new AtomicInteger();
        AtomicInteger operationCalls = new AtomicInteger();
        InMemoryCapabilityRegistry registry = registry(OperationKind.EXECUTE, RiskClass.LOW, null);
        CapabilityInvocationService service = new CapabilityInvocationService(registry,
                (ctx, cap, op) -> { authorizationCalls.incrementAndGet(); return CapabilityAuthorizationPort.AuthorizationDecision.allow(); },
                (ctx, cap, op) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND,
                operations(operationCalls),
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.invalid("SCHEMA_MISMATCH"));

        assertEquals(CapabilityInvocationException.Code.INPUT_SCHEMA_INVALID,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(1, authorizationCalls.get());
        assertEquals(0, operationCalls.get());
    }

    @Test
    void schemaValidatorFailureFailsClosed() {
        AtomicInteger operationCalls = new AtomicInteger();
        InMemoryCapabilityRegistry registry = registry(OperationKind.READ, RiskClass.LOW, null);
        CapabilityInvocationService service = new CapabilityInvocationService(registry,
                (ctx, cap, op) -> CapabilityAuthorizationPort.AuthorizationDecision.allow(),
                (ctx, cap, op) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND,
                operations(operationCalls),
                (json, schema, version) -> { throw new IllegalStateException("schema registry offline"); });

        assertEquals(CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, operationCalls.get());
    }

    @Test
    void unauthorizedCallerDoesNotReachSchemaValidator() {
        AtomicInteger validationCalls = new AtomicInteger();
        InMemoryCapabilityRegistry registry = registry(OperationKind.READ, RiskClass.LOW, null);
        CapabilityInvocationService service = new CapabilityInvocationService(registry,
                (ctx, cap, op) -> CapabilityAuthorizationPort.AuthorizationDecision.deny(),
                (ctx, cap, op) -> CapabilityApprovalPort.ApprovalDecision.NOT_FOUND,
                operations(new AtomicInteger()),
                (json, schema, version) -> { validationCalls.incrementAndGet(); return InputSchemaValidationPort.ValidationResult.valid(); });

        assertEquals(CapabilityInvocationException.Code.FORBIDDEN,
                assertThrows(CapabilityInvocationException.class, () -> service.invoke(command(), context)).code());
        assertEquals(0, validationCalls.get());
    }

    private InMemoryCapabilityRegistry registry(OperationKind kind, RiskClass risk, String approvalRef) {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        OperationDescriptor descriptor = new OperationDescriptor(operationId, kind, "in", "1.0.0", "out", "1.0.0",
                Set.of("finance.payment.post"), risk, approvalRef);
        registry.register(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"),
                "finance", List.of(), List.of(descriptor)), true);
        return registry;
    }

    private CapabilityInvocationService service(OperationKind kind, RiskClass risk, String approvalRef,
                                                  CapabilityAuthorizationPort.AuthorizationDecision auth,
                                                  CapabilityApprovalPort.ApprovalDecision approval,
                                                  CapabilityOperationPort operations) {
        return service(kind, risk, approvalRef, auth, (ctx, cap, op) -> approval, operations);
    }

    private CapabilityInvocationService service(OperationKind kind, RiskClass risk, String approvalRef,
                                                  CapabilityAuthorizationPort.AuthorizationDecision auth,
                                                  CapabilityApprovalPort approvals,
                                                  CapabilityOperationPort operations) {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        OperationDescriptor descriptor = new OperationDescriptor(operationId, kind, "in", "1.0.0", "out", "1.0.0",
                Set.of("finance.payment.post"), risk, approvalRef);
        registry.register(new CapabilityManifest(capability, CapabilityVersion.parse("1.0.0"),
                "finance", List.of(), List.of(descriptor)), true);
        return new CapabilityInvocationService(registry, (ctx, cap, op) -> auth, approvals, operations,
                (json, schema, version) -> InputSchemaValidationPort.ValidationResult.valid());
    }

    private CapabilityOperationPort operations(AtomicInteger calls) {
        return new CapabilityOperationPort() {
            public OperationResult read(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult propose(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
            public OperationResult execute(OperationInvocation invocation) { calls.incrementAndGet(); return new OperationResult("{\"ok\":true}"); }
        };
    }

    private InvocationCommand command() {
        return new InvocationCommand(capability, operationId, "{\"amount\":100}");
    }
}
