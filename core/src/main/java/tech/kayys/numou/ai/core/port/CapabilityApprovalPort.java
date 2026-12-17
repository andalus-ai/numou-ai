package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.RequestContext;

/**
 * Queries the authoritative approval owner. It must verify an actual approval
 * record for this caller, tenant, operation, and request; prompts are not approvals.
 */
@FunctionalInterface
public interface CapabilityApprovalPort {
    ApprovalDecision checkApproval(RequestContext context, CapabilityId capabilityId,
                                   OperationDescriptor operation);

    enum ApprovalDecision {
        APPROVED,
        PENDING,
        REJECTED,
        NOT_FOUND
    }
}
