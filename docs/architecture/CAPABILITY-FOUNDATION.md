# M0.6 — Capability Foundation

## Purpose

The capability foundation describes which Numou AI domain capabilities are part of a deployment, their contracts, their dependencies, and the operations they declare. It is deliberately independent of Andalus, Quarkus, CDI, gRPC, MCP, and persistence implementations.

A capability is a deployable/composable unit of domain intelligence. It is not an agent runtime, a business service, or an authorization boundary.

## Ownership

- Numou AI contracts own stable capability and operation metadata.
- Numou AI core owns registration, enablement, and discovery application behavior.
- Andalus owns generic agent execution and orchestration.
- The owning Numou domain service owns business invariants, authorization, and final state changes.

## Contract model

| Type | Responsibility |
|---|---|
| `CapabilityId` | Stable lowercase capability identifier |
| `CapabilityVersion` | Strict numeric `MAJOR.MINOR.PATCH` version |
| `CapabilityDependency` | Required/optional dependency and compatible version |
| `CapabilityManifest` | Immutable declaration of a capability, domain, dependencies, and operations |
| `OperationId` | Stable operation identifier within a capability |
| `OperationDescriptor` | Input/output schema identifiers, effect kind, permissions, risk, and approval metadata |
| `CapabilityRegistry` | Core port for registration, explicit enablement, discovery, and operation resolution |

Dependency version constraints currently support an exact version or the explicit wildcard `*`. This is intentionally narrower than a full semantic-version range language; range semantics should be added only with a documented compatibility policy.

## Lifecycle

1. **Declare:** construct an immutable manifest with stable IDs, version, dependencies, and operation descriptors.
2. **Register:** validate uniqueness, dependency presence/compatibility, and acyclic dependency graph.
3. **Enable:** explicitly opt the capability into the deployment. Registration does not imply enablement.
4. **Discover:** list capabilities that are enabled and whose required dependencies are also enabled.
5. **Resolve:** resolve an operation only when its capability is effectively enabled.
6. **Authorize and invoke:** the application/adapter authenticates the caller and the owning Numou service authorizes the requested action against current tenant, subject, resource, action, and policy. Registry resolution is not authorization.

Disabling a required dependency makes dependent capabilities unavailable without deleting their registrations. Optional dependencies do not gate availability.

## Operation semantics

- `READ`: side-effect-free query. Sensitive reads still require authorization.
- `PROPOSE`: creates a preview or proposal; it must not commit business state.
- `EXECUTE`: requests a business action through the owning domain's public API. The domain service performs final validation and owns the transaction.

Each descriptor declares schema identifiers and versions, required permission identifiers, and a risk class. HIGH/CRITICAL EXECUTE descriptors must include an approval-policy reference. This metadata does not record approval or bypass the approval owner's workflow.

## Security invariants

- A manifest is metadata, never a grant.
- Permission identifiers are policy inputs, never caller claims.
- Discovery is not permission to invoke.
- A model, prompt, agent identity, tool argument, or capability ID cannot establish caller identity or tenant authority.
- Authorization is re-evaluated at the owning Numou boundary for each invocation.
- Domain services retain final invariant validation and transaction ownership.

## Current implementation

Implemented in the existing Java 21 modules:

- `contracts`: IDs, versions, dependencies, operation descriptors, operation kinds, risk classes, and manifests.
- `core`: registry port and in-memory registry implementation.
- Unit tests: duplicate registration, missing required dependency, missing optional dependency, incompatible dependency version, disabled capability, required dependency enablement, dependency cycles, and high-risk execution approval metadata.

The in-memory registry is deterministic and synchronized for local composition/tests. It is not durable, distributed, hot-reloadable, or a security enforcement point. Production deployments need an explicit composition/configuration adapter and operational lifecycle policy before adopting a persistent or distributed registry.

## Deferred

- Full semantic-version range and migration compatibility policy.
- Manifest signing, artifact provenance, and trust policy for third-party packs.
- Configuration schema validation and secret-reference resolution.
- Health, startup readiness, and runtime capability lifecycle.
- Durable/distributed registry and dynamic reconfiguration.
- Tenant-specific capability visibility and policy-filtered discovery.
- Domain-pack implementations and Andalus adapters.

These are separate concerns and should not be smuggled into the initial registry abstraction.
