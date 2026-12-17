package tech.kayys.numou.ai.contracts;

import java.util.Objects;
import java.util.Optional;

/**
 * Validated identity and correlation context created at a trusted ingress.
 * This type deliberately contains no bearer tokens or permission claims.
 */
public record RequestContext(
        String servicePrincipalId,
        Optional<String> delegatedSubjectId,
        String tenantId,
        String correlationId,
        Optional<String> idempotencyKey,
        String contractVersion) {

    public RequestContext {
        servicePrincipalId = required(servicePrincipalId, "servicePrincipalId", 128);
        delegatedSubjectId = Objects.requireNonNull(delegatedSubjectId, "delegatedSubjectId")
                .map(value -> required(value, "delegatedSubjectId", 128));
        tenantId = required(tenantId, "tenantId", 128);
        correlationId = required(correlationId, "correlationId", 128);
        idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey")
                .map(value -> required(value, "idempotencyKey", 256));
        contractVersion = required(contractVersion, "contractVersion", 32);
    }

    private static String required(String value, String field, int maxLength) {
        Objects.requireNonNull(value, field);
        String normalized = value.trim();
        if (normalized.isEmpty() || normalized.length() > maxLength) {
            throw new IllegalArgumentException(field + " must contain 1.." + maxLength + " characters");
        }
        return normalized;
    }
}
