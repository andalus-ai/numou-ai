package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityManifest;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.RequestContext;
import tech.kayys.numou.ai.contracts.RequestFingerprint;

/**
 * Queries the authoritative approval owner for approval bound to the exact
 * invocation. The owner must verify tenant, service principal, delegated
 * subject, capability ID/version, operation, request fingerprint, expiry,
 * and approval lifecycle. Prompts and model-supplied approval IDs are not proof.
 *
 * Implementations must not treat this check as an atomic consume operation.
 * Single-use approval consumption must be coordinated with the owning domain
 * transaction or its durable workflow/outbox.
 *
 * For an idempotent retry, APPROVED may mean either currently approved or
 * previously consumed for this exact tenant/idempotency-key/fingerprint tuple.
 * ALREADY_CONSUMED must mean the approval belongs to a different invocation
 * or cannot be proven to match this exact retry.
 */
@FunctionalInterface
public interface CapabilityApprovalPort {
    ApprovalDecision checkApproval(RequestContext context, CapabilityManifest capability,
                                   OperationDescriptor operation, RequestFingerprint fingerprint);

    enum ApprovalDecision {
        APPROVED,
        PENDING,
        REJECTED,
        NOT_FOUND,
        EXPIRED,
        BINDING_MISMATCH,
        ALREADY_CONSUMED
    }
}
