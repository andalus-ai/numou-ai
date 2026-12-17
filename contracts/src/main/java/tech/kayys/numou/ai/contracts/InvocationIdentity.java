package tech.kayys.numou.ai.contracts;

import java.util.Objects;

/**
 * Stable idempotency scope for one tenant/capability/operation/key tuple.
 * The key is opaque and must be supplied by a trusted caller/ingress adapter.
 */
public record InvocationIdentity(
        String tenantId,
        CapabilityId capabilityId,
        OperationId operationId,
        String idempotencyKey) {

    public InvocationIdentity {
        tenantId = required(tenantId, "tenantId", 128);
        Objects.requireNonNull(capabilityId, "capabilityId");
        Objects.requireNonNull(operationId, "operationId");
        idempotencyKey = required(idempotencyKey, "idempotencyKey", 256);
    }

    public static InvocationIdentity from(RequestContext context,
                                          CapabilityId capabilityId,
                                          OperationId operationId) {
        Objects.requireNonNull(context, "context");
        String key = context.idempotencyKey()
                .orElseThrow(() -> new IllegalArgumentException("An idempotency key is required"));
        return new InvocationIdentity(context.tenantId(), capabilityId, operationId, key);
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
