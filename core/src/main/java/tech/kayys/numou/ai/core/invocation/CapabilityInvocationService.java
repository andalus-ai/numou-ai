package tech.kayys.numou.ai.core.invocation;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.CapabilityManifest;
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
import tech.kayys.numou.ai.core.port.InvocationAuditPort;
import tech.kayys.numou.ai.core.audit.InvocationAuditEvent;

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
    private final LeasedCapabilityDispatcher leasedDispatcher;
    private final InvocationAuditPort audit;

    public CapabilityInvocationService(CapabilityRegistry registry,
                                       CapabilityAuthorizationPort authorization,
                                       CapabilityApprovalPort approvals,
                                       CapabilityOperationPort operations,
                                       InputSchemaValidationPort inputSchemas,
                                       InvocationFingerprintPort fingerprints,
                                       InvocationIdempotencyPort idempotency,
                                       InvocationAuditPort audit) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.inputSchemas = Objects.requireNonNull(inputSchemas, "inputSchemas");
        this.fingerprints = Objects.requireNonNull(fingerprints, "fingerprints");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.leasedDispatcher = null;
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    /**
     * Preferred constructor for deployments using a durable, fenced lease store.
     * The legacy constructor remains temporarily for source migration only.
     */
    public CapabilityInvocationService(CapabilityRegistry registry,
                                       CapabilityAuthorizationPort authorization,
                                       CapabilityApprovalPort approvals,
                                       CapabilityOperationPort operations,
                                       InputSchemaValidationPort inputSchemas,
                                       InvocationFingerprintPort fingerprints,
                                       tech.kayys.numou.ai.core.port.LeasedInvocationIdempotencyPort idempotency,
                                       InvocationAuditPort audit) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.inputSchemas = Objects.requireNonNull(inputSchemas, "inputSchemas");
        this.fingerprints = Objects.requireNonNull(fingerprints, "fingerprints");
        this.idempotency = null;
        this.leasedDispatcher = new LeasedCapabilityDispatcher(
                Objects.requireNonNull(idempotency, "idempotency"), operations);
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    public CapabilityOperationPort.OperationResult invoke(InvocationCommand command,
                                                            RequestContext context) {
        return invoke(command, context, InvocationControl.defaultControl());
    }

    public CapabilityOperationPort.OperationResult invoke(InvocationCommand command,
                                                            RequestContext context,
                                                            InvocationControl control) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(control, "control");
        checkControl(control);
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

        final CapabilityAuthorizationPort.AuthorizationDecision decision;
        try {
            decision = authorization.authorize(context, command.capabilityId(), descriptor);
        } catch (RuntimeException exception) {
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.AUTHORIZATION,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.AUTHORIZATION_UNAVAILABLE);
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.AUTHORIZATION_UNAVAILABLE,
                    "Authorization could not be established", exception);
        }
        if (decision == null || !decision.allowed()) {
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.AUTHORIZATION,
                    InvocationAuditEvent.Outcome.DENIED, CapabilityInvocationException.Code.FORBIDDEN);
            throw failure(CapabilityInvocationException.Code.FORBIDDEN,
                    "Caller is not authorized for this operation");
        }
        audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.AUTHORIZATION,
                InvocationAuditEvent.Outcome.ALLOWED, null);

        final InputSchemaValidationPort.ValidationResult validation;
        try {
            validation = inputSchemas.validate(command.inputJson(),
                    descriptor.inputSchemaId(), descriptor.inputSchemaVersion());
        } catch (RuntimeException exception) {
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.INPUT_VALIDATION,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE);
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE,
                    "Input contract validation is unavailable", exception);
        }
        if (validation == null) {
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.INPUT_VALIDATION,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE);
            throw failure(CapabilityInvocationException.Code.INPUT_SCHEMA_UNAVAILABLE,
                    "Input contract validation returned no decision");
        }
        if (!validation.valid()) {
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.INPUT_VALIDATION,
                    InvocationAuditEvent.Outcome.INVALID, CapabilityInvocationException.Code.INPUT_SCHEMA_INVALID);
            throw failure(CapabilityInvocationException.Code.INPUT_SCHEMA_INVALID,
                    "Input does not satisfy the operation contract");
        }
        audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.INPUT_VALIDATION,
                InvocationAuditEvent.Outcome.VALID, null);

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
                audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.IDEMPOTENCY,
                        InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE);
                throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                        "Invocation fingerprint could not be established", exception);
            }
        }

        CapabilityOperationPort.OperationInvocation invocation =
                new CapabilityOperationPort.OperationInvocation(
                        context, command.capabilityId(), descriptor, command.inputJson(), control,
                        identity, fingerprint);

        checkControl(control);
        enforceApprovalIfRequired(context, manifest, descriptor, fingerprint);
        checkControl(control);

        if (descriptor.kind() == OperationKind.READ) {
            checkControl(control);
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.DISPATCH,
                    InvocationAuditEvent.Outcome.STARTED, null);
            CapabilityOperationPort.OperationResult readResult;
            try {
                readResult = dispatch(invocation);
            } catch (RuntimeException exception) {
                CapabilityInvocationException mapped = mapDomainFailure(exception);
                audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.DISPATCH,
                        InvocationAuditEvent.Outcome.FAILED, mapped.code());
                throw mapped;
            }
            audit(context, manifest, descriptor, null, InvocationAuditEvent.Stage.DISPATCH,
                    InvocationAuditEvent.Outcome.COMPLETED, null);
            return readResult;
        }

        checkControl(control);
        if (leasedDispatcher != null) {
            final CapabilityOperationPort.OperationResult leasedResult;
            try {
                leasedResult = leasedDispatcher.dispatch(invocation, status -> {
                    InvocationAuditEvent.Outcome outcome = switch (status) {
                        case ACQUIRED -> InvocationAuditEvent.Outcome.CLAIMED;
                        case COMPLETED -> InvocationAuditEvent.Outcome.REPLAYED;
                        case IN_PROGRESS -> InvocationAuditEvent.Outcome.IN_PROGRESS;
                        case CONFLICT -> InvocationAuditEvent.Outcome.CONFLICT;
                        case RECOVERY_REQUIRED -> InvocationAuditEvent.Outcome.RECOVERY_REQUIRED;
                    };
                    audit(context, manifest, descriptor, fingerprint,
                            InvocationAuditEvent.Stage.IDEMPOTENCY, outcome,
                            status == tech.kayys.numou.ai.core.port.LeasedInvocationIdempotencyPort.AcquisitionStatus.RECOVERY_REQUIRED
                                    ? CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE : null);
                });
            } catch (RuntimeException exception) {
                CapabilityInvocationException mapped = exception instanceof CapabilityInvocationException known
                        ? known : mapDomainFailure(exception);
                audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.DISPATCH,
                        InvocationAuditEvent.Outcome.FAILED, mapped.code());
                throw mapped;
            }
            audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.DISPATCH,
                    InvocationAuditEvent.Outcome.COMPLETED, null);
            return leasedResult;
        }

        final InvocationIdempotencyPort.ClaimResult claim;
        try {
            claim = idempotency.claim(identity, fingerprint);
        } catch (RuntimeException exception) {
            audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE);
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Idempotency status could not be established", exception);
        }
        if (claim == null || claim.status() == null) {
            audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE);
            throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Idempotency store returned no decision");
        }
        switch (claim.status()) {
            case COMPLETED -> {
                audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                        InvocationAuditEvent.Outcome.REPLAYED, null);
                return claim.replayResult();
            }
            case IN_PROGRESS -> {
                audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                        InvocationAuditEvent.Outcome.IN_PROGRESS, CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS);
                throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_IN_PROGRESS,
                        "An invocation with this key is already in progress");
            }
            case CONFLICT -> {
                audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                        InvocationAuditEvent.Outcome.CONFLICT, CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT);
                throw failure(CapabilityInvocationException.Code.IDEMPOTENCY_CONFLICT,
                        "The idempotency key was already used for a different request");
            }
            case CLAIMED -> audit(context, manifest, descriptor, fingerprint,
                    InvocationAuditEvent.Stage.IDEMPOTENCY, InvocationAuditEvent.Outcome.CLAIMED, null);
        }

        checkControl(control);
        audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.DISPATCH,
                InvocationAuditEvent.Outcome.STARTED, null);
        final CapabilityOperationPort.OperationResult result;
        try {
            result = dispatch(invocation);
        } catch (RuntimeException exception) {
            CapabilityInvocationException mapped = mapDomainFailure(exception);
            audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.DISPATCH,
                    InvocationAuditEvent.Outcome.FAILED, mapped.code());
            throw mapped;
        }
        try {
            idempotency.complete(identity, fingerprint, result);
        } catch (RuntimeException exception) {
            // The domain operation may already have committed. Keep the claim
            // unresolved for reconciliation; do not release it and invite replay.
            audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.IDEMPOTENCY,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE);
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.IDEMPOTENCY_UNAVAILABLE,
                    "Operation completed but its replay record could not be persisted", exception);
        }
        audit(context, manifest, descriptor, fingerprint, InvocationAuditEvent.Stage.DISPATCH,
                InvocationAuditEvent.Outcome.COMPLETED, null);
        return result;
    }

    private static void checkControl(InvocationControl control) {
        try {
            control.check();
        } catch (InvocationTerminatedException exception) {
            CapabilityInvocationException.Code code = exception.reason()
                    == InvocationTerminatedException.Reason.CANCELLED
                    ? CapabilityInvocationException.Code.CANCELLED
                    : CapabilityInvocationException.Code.DEADLINE_EXCEEDED;
            throw new CapabilityInvocationException(code,
                    code == CapabilityInvocationException.Code.CANCELLED
                            ? "Invocation cancellation was requested" : "Invocation deadline was exceeded",
                    exception, false);
        }
    }

    private static CapabilityInvocationException mapDomainFailure(RuntimeException exception) {
        if (exception instanceof InvocationTerminatedException terminated) {
            CapabilityInvocationException.Code code = terminated.reason()
                    == InvocationTerminatedException.Reason.CANCELLED
                    ? CapabilityInvocationException.Code.CANCELLED
                    : CapabilityInvocationException.Code.DEADLINE_EXCEEDED;
            return new CapabilityInvocationException(code,
                    code == CapabilityInvocationException.Code.CANCELLED
                            ? "Invocation was cancelled" : "Invocation deadline was exceeded",
                    terminated, false);
        }
        if (exception instanceof DomainOperationException domain) {
            return switch (domain.category()) {
                case VALIDATION, REJECTED -> new CapabilityInvocationException(
                        CapabilityInvocationException.Code.DOMAIN_REJECTED,
                        "The domain operation was rejected", domain, false);
                case CONFLICT -> new CapabilityInvocationException(
                        CapabilityInvocationException.Code.DOMAIN_CONFLICT,
                        "The domain operation conflicts with current state", domain, false);
                case UNAVAILABLE, TIMEOUT -> new CapabilityInvocationException(
                        CapabilityInvocationException.Code.DOMAIN_UNAVAILABLE,
                        "The domain service is temporarily unavailable", domain, domain.retryable());
                case CANCELLED -> new CapabilityInvocationException(
                        CapabilityInvocationException.Code.CANCELLED,
                        "The domain operation was cancelled", domain, false);
                case UNKNOWN -> new CapabilityInvocationException(
                        CapabilityInvocationException.Code.DOMAIN_OPERATION_FAILED,
                        "The domain operation failed", domain, domain.retryable());
            };
        }
        return new CapabilityInvocationException(CapabilityInvocationException.Code.DOMAIN_OPERATION_FAILED,
                "The domain operation failed", exception, false);
    }

    private void audit(RequestContext context, tech.kayys.numou.ai.contracts.CapabilityManifest manifest,
                       OperationDescriptor descriptor, RequestFingerprint fingerprint,
                       InvocationAuditEvent.Stage stage, InvocationAuditEvent.Outcome outcome,
                       CapabilityInvocationException.Code failureCode) {
        try {
            audit.append(InvocationAuditEvent.create(context, manifest.capabilityId(),
                    manifest.version().toString(), descriptor.operationId(), descriptor.kind(),
                    stage, outcome, fingerprint == null ? null : fingerprint.sha256(),
                    failureCode == null ? null : failureCode.name()));
        } catch (RuntimeException exception) {
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.AUDIT_UNAVAILABLE,
                    "Invocation audit could not be persisted", exception);
        }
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
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.FAILED, CapabilityInvocationException.Code.APPROVAL_UNAVAILABLE);
            throw new CapabilityInvocationException(CapabilityInvocationException.Code.APPROVAL_UNAVAILABLE,
                    "Approval status could not be established", exception);
        }

        if (decision == CapabilityApprovalPort.ApprovalDecision.APPROVED) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.APPROVED, null);
            return;
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.REJECTED) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.REJECTED, CapabilityInvocationException.Code.APPROVAL_REJECTED);
            throw failure(CapabilityInvocationException.Code.APPROVAL_REJECTED,
                    "The required approval was rejected");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.EXPIRED) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.REJECTED, CapabilityInvocationException.Code.APPROVAL_EXPIRED);
            throw failure(CapabilityInvocationException.Code.APPROVAL_EXPIRED,
                    "The approval has expired");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.BINDING_MISMATCH) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.REJECTED, CapabilityInvocationException.Code.APPROVAL_BINDING_MISMATCH);
            throw failure(CapabilityInvocationException.Code.APPROVAL_BINDING_MISMATCH,
                    "The approval does not match this invocation");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.ALREADY_CONSUMED) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.REJECTED, CapabilityInvocationException.Code.APPROVAL_ALREADY_CONSUMED);
            throw failure(CapabilityInvocationException.Code.APPROVAL_ALREADY_CONSUMED,
                    "The approval was consumed by another invocation");
        }
        if (decision == CapabilityApprovalPort.ApprovalDecision.PENDING) {
            audit(context, capability, descriptor, fingerprint, InvocationAuditEvent.Stage.APPROVAL,
                    InvocationAuditEvent.Outcome.PENDING, CapabilityInvocationException.Code.APPROVAL_REQUIRED);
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
