package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.core.audit.InvocationAuditEvent;

/**
 * Durable, privacy-minimized audit sink. Implementations must be idempotent
 * by eventId and should persist through a transactional outbox or equivalent.
 * This is an audit record contract, not an observability/logging facade.
 */
@FunctionalInterface
public interface InvocationAuditPort {
    void append(InvocationAuditEvent event);
}
