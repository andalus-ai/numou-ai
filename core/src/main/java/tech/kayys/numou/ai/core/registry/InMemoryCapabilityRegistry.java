package tech.kayys.numou.ai.core.registry;

import tech.kayys.numou.ai.contracts.CapabilityDependency;
import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.CapabilityManifest;
import tech.kayys.numou.ai.contracts.OperationDescriptor;
import tech.kayys.numou.ai.contracts.OperationId;
import tech.kayys.numou.ai.core.port.CapabilityRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Small deterministic registry for composition roots and tests.
 * Production persistence/distributed discovery belongs in an adapter.
 */
public final class InMemoryCapabilityRegistry implements CapabilityRegistry {
    private final Map<CapabilityId, Registration> registrations = new LinkedHashMap<>();

    @Override
    public synchronized void register(CapabilityManifest manifest, boolean enabled) {
        Objects.requireNonNull(manifest, "manifest");
        if (registrations.containsKey(manifest.capabilityId())) {
            throw new IllegalArgumentException("Capability is already registered: " + manifest.capabilityId().value());
        }
        validateDependencies(manifest);
        registrations.put(manifest.capabilityId(), new Registration(manifest, enabled));
        try {
            validateAcyclicGraph();
        } catch (RuntimeException exception) {
            registrations.remove(manifest.capabilityId());
            throw exception;
        }
    }

    @Override
    public synchronized void setEnabled(CapabilityId capabilityId, boolean enabled) {
        Registration registration = requireRegistration(capabilityId);
        registrations.put(capabilityId, new Registration(registration.manifest(), enabled));
    }

    @Override
    public synchronized List<CapabilityManifest> discoverEnabled() {
        return registrations.values().stream()
                .filter(registration -> isAvailable(registration.manifest().capabilityId(), new java.util.HashSet<>()))
                .map(Registration::manifest)
                .toList();
    }

    @Override
    public synchronized Optional<OperationDescriptor> resolveEnabledOperation(
            CapabilityId capabilityId, OperationId operationId) {
        Registration registration = registrations.get(Objects.requireNonNull(capabilityId, "capabilityId"));
        if (registration == null || !isAvailable(capabilityId, new java.util.HashSet<>())) {
            return Optional.empty();
        }
        return registration.manifest().operations().stream()
                .filter(operation -> operation.operationId().equals(operationId))
                .findFirst();
    }

    private void validateDependencies(CapabilityManifest manifest) {
        for (CapabilityDependency dependency : manifest.dependencies()) {
            Registration target = registrations.get(dependency.capabilityId());
            if (target == null) {
                if (dependency.required()) {
                    throw new IllegalArgumentException("Missing required capability dependency: "
                            + dependency.capabilityId().value());
                }
                continue;
            }
            if (!dependency.accepts(target.manifest().version())) {
                throw new IllegalArgumentException("Incompatible version for capability dependency: "
                        + dependency.capabilityId().value());
            }
        }
    }

    private void validateAcyclicGraph() {
        Map<CapabilityId, Integer> states = new LinkedHashMap<>();
        for (CapabilityId id : registrations.keySet()) {
            visit(id, states);
        }
    }

    private void visit(CapabilityId id, Map<CapabilityId, Integer> states) {
        int state = states.getOrDefault(id, 0);
        if (state == 1) {
            throw new IllegalArgumentException("Capability dependency cycle detected at " + id.value());
        }
        if (state == 2) {
            return;
        }
        states.put(id, 1);
        Registration registration = registrations.get(id);
        for (CapabilityDependency dependency : registration.manifest().dependencies()) {
            if (registrations.containsKey(dependency.capabilityId())) {
                visit(dependency.capabilityId(), states);
            }
        }
        states.put(id, 2);
    }


    private boolean isAvailable(CapabilityId id, java.util.Set<CapabilityId> visiting) {
        Registration registration = registrations.get(id);
        if (registration == null || !registration.enabled() || !visiting.add(id)) {
            return false;
        }
        for (CapabilityDependency dependency : registration.manifest().dependencies()) {
            if (dependency.required() && !isAvailable(dependency.capabilityId(), visiting)) {
                visiting.remove(id);
                return false;
            }
        }
        visiting.remove(id);
        return true;
    }

    private Registration requireRegistration(CapabilityId id) {
        Registration registration = registrations.get(Objects.requireNonNull(id, "capabilityId"));
        if (registration == null) {
            throw new IllegalArgumentException("Capability is not registered: " + id.value());
        }
        return registration;
    }

    private record Registration(CapabilityManifest manifest, boolean enabled) { }
}
