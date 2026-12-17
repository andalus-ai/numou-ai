package tech.kayys.numou.ai.contracts;

import java.util.Objects;
import java.util.Set;

/** Declarative operation metadata. Permission identifiers are policy inputs, not grants. */
public record OperationDescriptor(
        OperationId operationId,
        OperationKind kind,
        String inputSchemaId,
        String inputSchemaVersion,
        String outputSchemaId,
        String outputSchemaVersion,
        Set<String> requiredPermissionIds,
        RiskClass riskClass,
        String approvalPolicyRef) {

    public OperationDescriptor {
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(kind, "kind");
        inputSchemaId = requiredText(inputSchemaId, "inputSchemaId");
        inputSchemaVersion = requiredText(inputSchemaVersion, "inputSchemaVersion");
        outputSchemaId = requiredText(outputSchemaId, "outputSchemaId");
        outputSchemaVersion = requiredText(outputSchemaVersion, "outputSchemaVersion");
        Objects.requireNonNull(riskClass, "riskClass");
        requiredPermissionIds = Set.copyOf(Objects.requireNonNull(requiredPermissionIds, "requiredPermissionIds"));
        if (requiredPermissionIds.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("Permission identifiers must not be blank");
        }
        if (approvalPolicyRef != null && approvalPolicyRef.isBlank()) {
            throw new IllegalArgumentException("approvalPolicyRef must be null or non-blank");
        }
        if (kind == OperationKind.READ && riskClass == RiskClass.CRITICAL) {
            throw new IllegalArgumentException("READ operations cannot be classified as CRITICAL");
        }
    }

    private static String requiredText(String value, String name) {
        Objects.requireNonNull(value, name);
        String normalized = value.trim();
        if (normalized.isEmpty() || normalized.length() > 160) {
            throw new IllegalArgumentException(name + " must contain 1..160 characters");
        }
        return normalized;
    }
}
