package tech.kayys.numou.ai.contracts;

import java.util.List;
import java.util.Objects;

/** Immutable declaration of one independently composable Numou AI capability. */
public record CapabilityManifest(
        CapabilityId capabilityId,
        CapabilityVersion version,
        String domain,
        List<CapabilityDependency> dependencies,
        List<OperationDescriptor> operations) {

    public CapabilityManifest {
        Objects.requireNonNull(capabilityId, "capabilityId");
        Objects.requireNonNull(version, "version");
        domain = Objects.requireNonNull(domain, "domain").trim();
        if (domain.isEmpty() || domain.length() > 80) {
            throw new IllegalArgumentException("domain must contain 1..80 characters");
        }
        dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
        operations = List.copyOf(Objects.requireNonNull(operations, "operations"));
        if (dependencies.stream().anyMatch(Objects::isNull) || operations.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Manifest collections must not contain null values");
        }
        long uniqueDependencies = dependencies.stream().map(CapabilityDependency::capabilityId).distinct().count();
        long uniqueOperations = operations.stream().map(OperationDescriptor::operationId).distinct().count();
        if (uniqueDependencies != dependencies.size()) {
            throw new IllegalArgumentException("A capability may declare each dependency only once");
        }
        if (uniqueOperations != operations.size()) {
            throw new IllegalArgumentException("Operation IDs must be unique within a capability");
        }
        if (dependencies.stream().anyMatch(dependency -> dependency.capabilityId().equals(capabilityId))) {
            throw new IllegalArgumentException("A capability cannot depend on itself");
        }
    }
}
