package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.RequestContext;

/**
 * Delegates the current authorization decision to Numou Security/domain policy.
 * Implementations must fail closed and must not trust caller-supplied claims.
 */
@FunctionalInterface
public interface CapabilityAuthorizationPort {
    AuthorizationDecision authorize(RequestContext context, CapabilityId capabilityId,
                                    OperationDescriptor operation);

    record AuthorizationDecision(boolean allowed) {
        public static AuthorizationDecision allow() { return new AuthorizationDecision(true); }
        public static AuthorizationDecision deny() { return new AuthorizationDecision(false); }
    }
}
