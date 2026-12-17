package tech.kayys.numou.ai.core.registry;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.ai.contracts.*;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryCapabilityRegistryTest {
    private final CapabilityId finance = new CapabilityId("finance");
    private final OperationId readSummary = new OperationId("read-summary");

    @Test
    void rejectsDuplicateCapabilityIds() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        registry.register(manifest(finance, List.of(), operation(readSummary)), true);
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(manifest(finance, List.of(), operation(readSummary)), true));
    }

    @Test
    void rejectsMissingRequiredDependency() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        CapabilityDependency dependency = new CapabilityDependency(new CapabilityId("identity"), "*", true);
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(manifest(finance, List.of(dependency), operation(readSummary)), true));
    }

    @Test
    void permitsMissingOptionalDependency() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        CapabilityDependency dependency = new CapabilityDependency(new CapabilityId("documents"), "*", false);
        registry.register(manifest(finance, List.of(dependency), operation(readSummary)), true);
        assertEquals(1, registry.discoverEnabled().size());
    }

    @Test
    void rejectsIncompatibleDependencyVersion() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        CapabilityId identity = new CapabilityId("identity");
        registry.register(manifest(identity, List.of(), operation(new OperationId("lookup"))), true);
        CapabilityDependency dependency = new CapabilityDependency(identity, "2.0.0", true);
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(manifest(finance, List.of(dependency), operation(readSummary)), true));
    }

    @Test
    void disabledCapabilityIsNotDiscoverableOrResolvable() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        registry.register(manifest(finance, List.of(), operation(readSummary)), false);
        assertTrue(registry.discoverEnabled().isEmpty());
        assertTrue(registry.resolveEnabledOperation(finance, readSummary).isEmpty());
        registry.setEnabled(finance, true);
        assertEquals(1, registry.discoverEnabled().size());
        assertTrue(registry.resolveEnabledOperation(finance, readSummary).isPresent());
    }

    @Test
    void discoveryDoesNotExposeAnAuthorizationDecision() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        registry.register(manifest(finance, List.of(), operation(readSummary)), true);
        OperationDescriptor discovered = registry.resolveEnabledOperation(finance, readSummary).orElseThrow();
        assertEquals(Set.of("finance.report.read"), discovered.requiredPermissionIds());
        // Registry metadata is descriptive only; authorization is intentionally not implemented here.
    }

    @Test
    void rejectsDependencyCyclesWhenOptionalDependenciesAreRegisteredLater() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        CapabilityId commerce = new CapabilityId("commerce");
        registry.register(manifest(finance,
                List.of(new CapabilityDependency(commerce, "*", false)), operation(readSummary)), true);
        assertThrows(IllegalArgumentException.class, () -> registry.register(
                manifest(commerce, List.of(new CapabilityDependency(finance, "*", true)),
                        operation(new OperationId("catalog-read"))), true));
        assertEquals(1, registry.discoverEnabled().size());
    }


    @Test
    void dependentCapabilityIsUnavailableWhenRequiredDependencyIsDisabled() {
        InMemoryCapabilityRegistry registry = new InMemoryCapabilityRegistry();
        CapabilityId identity = new CapabilityId("identity");
        registry.register(manifest(identity, List.of(), operation(new OperationId("lookup"))), false);
        CapabilityDependency dependency = new CapabilityDependency(identity, "*", true);
        registry.register(manifest(finance, List.of(dependency), operation(readSummary)), true);
        assertTrue(registry.resolveEnabledOperation(finance, readSummary).isEmpty());
        registry.setEnabled(identity, true);
        assertTrue(registry.resolveEnabledOperation(finance, readSummary).isPresent());
    }

    @Test
    void highRiskExecutionRequiresApprovalPolicyReference() {
        assertThrows(IllegalArgumentException.class, () -> new OperationDescriptor(
                new OperationId("post-payment"), OperationKind.EXECUTE, "payment-input", "1.0.0",
                "payment-output", "1.0.0", Set.of("finance.payment.execute"), RiskClass.CRITICAL, null));
    }

    private static CapabilityManifest manifest(CapabilityId id, List<CapabilityDependency> dependencies,
                                               OperationDescriptor operation) {
        return new CapabilityManifest(id, CapabilityVersion.parse("1.0.0"),
                id.value(), dependencies, List.of(operation));
    }

    private static OperationDescriptor operation(OperationId id) {
        return new OperationDescriptor(id, OperationKind.READ, "input", "1.0.0",
                "output", "1.0.0", Set.of("finance.report.read"), RiskClass.LOW, null);
    }
}
