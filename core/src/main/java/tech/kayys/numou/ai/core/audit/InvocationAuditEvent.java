package tech.kayys.numou.ai.core.audit;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.OperationId;
import tech.kayys.numou.ai.contracts.OperationKind;
import tech.kayys.numou.ai.contracts.RequestContext;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Privacy-minimized invocation audit event. Never include prompts, input/output
 * payloads, credentials, bearer tokens, approval IDs, or idempotency keys.
 */
public record InvocationAuditEvent(
        String eventId,
        Instant occurredAt,
        String tenantId,
        String servicePrincipalId,
        String delegatedSubjectId,
        String correlationId,
        CapabilityId capabilityId,
        String capabilityVersion,
        OperationId operationId,
        OperationKind operationKind,
        Stage stage,
        Outcome outcome,
        String requestFingerprint,
        String failureCode) {

    public InvocationAuditEvent {
        eventId = required(eventId, "eventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        tenantId = required(tenantId, "tenantId");
        servicePrincipalId = required(servicePrincipalId, "servicePrincipalId");
        correlationId = required(correlationId, "correlationId");
        Objects.requireNonNull(capabilityId, "capabilityId");
        capabilityVersion = required(capabilityVersion, "capabilityVersion");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(operationKind, "operationKind");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(outcome, "outcome");
        if (requestFingerprint != null && !requestFingerprint.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("requestFingerprint must be a SHA-256 hex digest");
        }
        if (failureCode != null && failureCode.length() > 64) {
            throw new IllegalArgumentException("failureCode is too long");
        }
    }

    public static InvocationAuditEvent create(RequestContext context,
            CapabilityId capabilityId, String capabilityVersion, OperationId operationId,
            OperationKind operationKind, Stage stage, Outcome outcome,
            String fingerprint, String failureCode) {
        return new InvocationAuditEvent(UUID.randomUUID().toString(), Instant.now(),
                context.tenantId(), context.servicePrincipalId(),
                context.delegatedSubjectId().orElse(null), context.correlationId(),
                capabilityId, capabilityVersion, operationId, operationKind,
                stage, outcome, fingerprint, failureCode);
    }

    private static String required(String value, String field) {
        Objects.requireNonNull(value, field);
        String normalized = value.trim();
        if (normalized.isEmpty() || normalized.length() > 128) {
            throw new IllegalArgumentException(field + " must contain 1..128 characters");
        }
        return normalized;
    }

    public enum Stage {
        AUTHORIZATION, INPUT_VALIDATION, APPROVAL, IDEMPOTENCY, DISPATCH
    }

    public enum Outcome {
        ALLOWED, DENIED, VALID, INVALID, APPROVED, PENDING, REJECTED,
        CLAIMED, REPLAYED, IN_PROGRESS, CONFLICT, RECOVERY_REQUIRED, STARTED, COMPLETED, FAILED
    }
}
