package tech.kayys.numou.ai.contracts;

import java.util.Objects;

/**
 * Dependency on another registered capability. A required dependency must be
 * present; an optional dependency may be absent. Version matching is exact
 * unless the explicit wildcard "*" is used.
 */
public record CapabilityDependency(CapabilityId capabilityId, String versionConstraint, boolean required) {
    public CapabilityDependency {
        Objects.requireNonNull(capabilityId, "capabilityId");
        Objects.requireNonNull(versionConstraint, "versionConstraint");
        versionConstraint = versionConstraint.trim();
        if (!"*".equals(versionConstraint)) {
            CapabilityVersion.parse(versionConstraint);
        }
    }

    public boolean accepts(CapabilityVersion version) {
        return "*".equals(versionConstraint) || version.toString().equals(versionConstraint);
    }
}
