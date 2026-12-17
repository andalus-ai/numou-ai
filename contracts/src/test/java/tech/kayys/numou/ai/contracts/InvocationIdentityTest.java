package tech.kayys.numou.ai.contracts;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class InvocationIdentityTest {
    @Test
    void createsIdentityFromTrustedContext() {
        RequestContext context = new RequestContext("numou-api", Optional.of("user-1"),
                "tenant-a", "corr-1", Optional.of("key-1"), "1");
        InvocationIdentity identity = InvocationIdentity.from(context,
                new CapabilityId("finance"), new OperationId("payment-post"));

        assertEquals("tenant-a", identity.tenantId());
        assertEquals("key-1", identity.idempotencyKey());
    }

    @Test
    void identityIsTenantScoped() {
        InvocationIdentity first = new InvocationIdentity("tenant-a", new CapabilityId("finance"),
                new OperationId("payment-post"), "same-key");
        InvocationIdentity second = new InvocationIdentity("tenant-b", new CapabilityId("finance"),
                new OperationId("payment-post"), "same-key");

        assertNotEquals(first, second);
    }

    @Test
    void requiresIdempotencyKeyWhenCreatedFromContext() {
        RequestContext context = new RequestContext("numou-api", Optional.empty(),
                "tenant-a", "corr-1", Optional.empty(), "1");

        assertThrows(IllegalArgumentException.class, () -> InvocationIdentity.from(context,
                new CapabilityId("finance"), new OperationId("payment-post")));
    }
}
