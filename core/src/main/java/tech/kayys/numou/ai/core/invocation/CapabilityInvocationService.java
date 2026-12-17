package tech.kayys.numou.ai.core.invocation;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.OperationId;
import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.contracts.OperationKind;
import tech.kayys.numou.ai.contracts.RiskClass;
import tech.kayys.numou.ai.contracts.RequestContext;
import tech.kayys.numou.ai.core.port.CapabilityApprovalPort;
import tech.kayys.numou.ai.core.port.CapabilityAuthorizationPort;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;
import tech.kayys.numou.ai.core.port.CapabilityRegistry;
import tech.kayys.numou.ai.core.port.InputSchemaValidationPort;
import tech.kayys.numou.ai.core.port.InvocationFingerprintPort;
import tech.kayys.numou.ai.core.port.InvocationIdempotencyPort;

import java.util.Objects;

/**
 * Orchestrates capability invocation without owning authentication, authorization
 * policy, approval records, or business transactions.
 */
public final class CapabilityInvocationService {
    private final CapabilityRegistry registry;
    private final CapabilityAuthorizationPort authorization;
    private final CapabilityApprovalPort approvals;
    private final CapabilityOperationPort operations;
    private final InputSchemaValidationPort inputSchemas;
    private final InvocationFingerprintPort fingerprints;
    private final InvocationIdempotencyPort idempotency;

    public CapabilityInvocationService(CapabilityRegistry registry,
                                       CapabilityAuthorizationPort authorization,
                                       CapabilityApprovalPort approvals,
                                       CapabilityOperationPort operations,
                                       InputSchemaValidationPort inputSchemas,
                                       InvocationFingerprintPort fingerprints,
                                       InvocationIdempotencyPort idempotency) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.inputSchemas = Objects.requireNonNull(inputSchemas, "inputSchemas");
        this.fingerprints = Objects.requireNonNull(fingerprints, "fingerprints");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    }

    public CapabilityOperationPort.OperationResult invoke(InvocationCommand command,
                                                            RequestContext context) {
        Objects.requireNonNull(command, "command");
        validateContext(context);

        var manifest = registry.discoverEnabled().stream()
                .filter(candidate -> candidate.capabilityId().equals(command.capabilityId()))
                .findFirst()
                .orElse(null);
        if (manifest == null) {
            throw failure(CapabilityInvocationException.Code.CAPABILITY_UNAVAILABLE,
                    "Capability is not enabled or available");
        }
        OperationDescriptor descriptor = registry
                .resolveEnabledOperation(command.capabilityId(), command.operationId())
                .orElseThrow(() -> failure(CapabilityInvocationException.Code.OPERATION_NOT_FOUND,
                        "Capability operation is unavailable"));

        CapabilityOperationPort.OperationInvocation invocation =
                new CapabilityOperationPort.OperationInvocation(
                        context, command.capabilityId(), descriptor, command.inputJson());

        final CapabilityAuthorizationPort.AuthorizationDecision decision;
        try {
            decision = authorization.authorize(context, command.capabilityId(), descriptor);
        } catch (RuntimeException exception) {
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.AUTHORIZATION_UNAVAILABLE,
                    "Authorization could not be established", exception);
        }
        if (decision == null || !decision.allowed()) {
            throw failure(CapabilityInvocationException.Code.FORBIDDEN,
                    "Caller is not authorized for this operation");
        }

        final InputSchemaValidationPort.ValidationResult validation;
        try {
            validation = inputSchemas.validate(command.inputJson(),
                    descriptor.inputSchemaId(), descriptor.inputSchemaVersion());
        } catch (RuntimeException exception) {
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE,
                    "Input contract validation is unavailable", exception);
        }
        if (validation == null) {
            throw failure(CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE,
                    "Input contract validation returned no decision");
        }
        if (!validation.valid()) {
            throw failure(CapabilityInvocationException.Code.INPUT_SCHEMA_INVALID,
                    "Input does not satisfy the operation contract");
        }

        final InvocationIdentity identity;
        final RequestFingerprint fingerprint;
        if (descriptor.kind() == OperationKind.READ) {
            identity = null;
            fingerprint = null;
        } else {
            try {
                identity = InvocationIdentity.from(context, command.capabilityId(), descriptor.operationId());
            } catch (IllegalArgumentException exception) {
                throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_KEY_REQUIRED,
                        "A valid idempotency key is required for this operation");
            }
            try {
                fingerprint = Objects.requireNonNull(
                        fingerprints.fingerprint(manifest, descriptor, command.inputJson()),
                        "fingerprint");
            } catch (RuntimeException exception) {
                throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                        "Invocation fingerprint could not be established", exception);
            }
        }

        enforceApprovalIfRequired(context, manifest, descriptor, fingerprint);

        if (descriptor.kind() == OperationKind.READ) {
            return dispatch(invocation);
        }

        final InvocationIdempotencyPort.ClaimResult claim;
        try {
            claim = idempotency.claim(identity, fingerprint);
        } catch (RuntimeException exception) {
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Idempotency status could not be established", exception);
        }
        if (claim == null || claim.status() == null) {
            throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Idempotency store returned no decision");
        }
        switch (claim.status()) {
            case COMPLETED -> { return claim.replayResult(); }
            case IN_PROGRESS -> throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS,
                    "An invocation with this key is already in progress");
            case CONFLICT -> throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT,
                    "The idempotency key was already used for a different request");
            case CLAIMED -> { /* this invocation owns the atomic claim */ }
        }

        CapabilityOperationPort.OperationResult result = dispatch(invocation);
        try {
            idempotency.complete(identity, fingerprint, result);
        } catch (RuntimeException exception) {
            // The domain operation may already have committed. Keep the claim
            // unresolved for reconciliation; do not release it and invite replay.
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Operation completed but its replay record could not be persisted", exception);
        }
        return result;
    }

    private CapabilityOperationPort.OperationResult dispatch(
            CapabilityOperationPort.OperationInvocation invocation) {
        return switch (invocation.operation().kind()) {
            case READ -> operations.read(invocation);
            case PROPOSE -> operations.propose(invocation);
            case EXECUTE -> operations.execute(invocation);
        };
    }

    private void enforceApprovalIfRequired(RequestContext context, CapabilityManifest capability,
                                           OperationDescriptor descriptor, RequestFingerprint fingerprint) {
        boolean approvalRequired = descriptor.kind() == OperationKind.EXECUTE
                && (descriptor.riskClass() == RiskClass.HIGH
                    || descriptor.riskClass() == RiskClass.CRITICAL);
        if (!approvalRequired) {
            return;
        }
        if (descriptor.approvalPolicyRef() == null) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_REQUIRED,
                    "An approval policy is required for this operation");
        }

        final CapabilityApprovalPort.ApprovalDecision decision;
        try {
            decision = approvals.checkApproval(context, capability, descriptor, fingerprint);
        } catch (RuntimeException exception) {
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.APPROVAL_UNAVAILABLE,
                    "Approval status could not be established", exception);
        }

        if (decision == CapabilityApprovalPort.ApprovalDecision.APPROVED) {
            return;
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.REJECTED) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_REJECTED,
                    "The required approval was rejected");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.EXPIRED) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_EXPIRED,
                    "The approval has expired");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.BINDING_MISMATCH) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_BINDING_MISMATCH,
                    "The approval does not match this invocation");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.ALREADY_CONSUMED) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_ALREADY_CONSUMED,
                    "The approval was consumed by another invocation");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.PENDING) {
            throw failure(CapabilityInvocationException.Code.APPROVAL_REQUIRED,
                    "The operation is waiting for approval");
        }
        throw failure(CapabilityInvocationException.Code.APPROVAL_REQUIRED,
                "A valid approval record was not found");
    }

    private static void validateContext(RequestContext context) {
        if (context == null) {
            throw failure(CapabilityInvocationException.Code.UNAUTHENTICATED_CONTEXT,
                    "A verified request context is required");
        }
        // RequestContext is expected to be created by a trusted transport adapter,
        // not deserialized directly from model/tool arguments.
        if (context.servicePrincipalId().isBlank() || context.tenantId().isBlank()
                || context.correlationId().isBlank()) {
            throw failure(CapabilityInvocationException.Code.UNAUTHENTICATED_CONTEXT,
                    "A complete authenticated tenant context is required");
        }
    }

    private static CapabilityInvocationException failure(CapabilityInvocationException.Code code,
                                                           String message) {
        return new CapabilityInvocationException(code, message);
    }

    public record InvocationCommand(CapabilityId capabilityId, OperationId operationId, String inputJson) {
        public InvocationCommand {
            Objects.requireNonNull(capabilityId, "capabilityId");
            Objects.requireNonNull(operationId, "operationId");
            if (inputJson == null || inputJson.isBlank() || inputJson.length() > 1_000_000) {
                throw new IllegalArgumentException("inputJson must contain 1..1000000 characters");
            }
        }
    }
}
