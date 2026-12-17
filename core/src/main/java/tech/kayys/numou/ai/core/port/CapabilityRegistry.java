package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.CapabilityManifest;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.OperationId;

import java.util.List;
import java.util.Optional;

/**
 * Registry port for deployment composition and discovery.
 * Discovery does not authorize a caller to invoke an operation.
 */
public interface CapabilityRegistry {
    void register(CapabilityManifest manifest, boolean enabled);

    void setEnabled(CapabilityId capabilityId, boolean enabled);

    List<CapabilityManifest> discoverEnabled();

    Optional<OperationDescriptor> resolveEnabledOperation(CapabilityId capabilityId, OperationId operationId);
}
