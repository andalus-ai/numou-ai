# Deployment Modes and Optional Module Model

## Decision

Numou AI is one capability platform with multiple deployment adapters. Embedded plugin, standalone service, native gRPC, and MCP are deployment/integration options—not separate product implementations.

The same Numou AI application services, capability manifests, policies, and domain adapters must be reused in every mode.

## Supported deployment profiles

| Profile | Topology | Preferred integration | Best fit |
|---|---|---|---|
| Embedded | Numou AI modules loaded in the Andalus host JVM | Andalus public Java APIs / plugin contracts | Lowest-hop deployment, single lifecycle and operational boundary |
| Remote | Numou AI runs as an independent service | Andalus native gRPC client/server contracts | Independent scaling, release cadence, isolation, separate resource profile |
| MCP-facing | Numou AI publishes selected capabilities to external clients | MCP | Interoperability with third-party agent clients and tools |
| Hybrid | Core orchestration integration is embedded or remote; selected AI/domain packs are separate | Native API/gRPC internally; MCP at interoperability edges | Large deployments, expensive inference/retrieval, domain-specific scaling |

A deployment may expose more than one integration surface. For example, a remote Numou AI service can use Andalus gRPC internally and publish a separately governed MCP endpoint externally.

## 1. Embedded plugin profile

Numou AI should be loadable as an optional Andalus integration/plugin, not a mandatory dependency of the Andalus runtime.

Responsibilities:
- Register Numou AI capabilities through supported Andalus extension points.
- Reuse the host's managed runtime, provider routing, tool execution, memory/retrieval, workflow, guardrails, HITL, and observability facilities.
- Register only the Numou AI capability packs enabled by the host application.
- Respect the host lifecycle: startup, readiness, configuration, health, graceful shutdown, and resource ownership.

Rules:
- Depend only on published Andalus APIs/SPI and supported extension contracts.
- Do not create a second Andalus runtime, duplicate provider/model registries, or shadow tool registries.
- Avoid hard coupling to Andalus implementation packages or private CDI beans.
- Make optional integrations genuinely optional: an Andalus installation without Numou AI must still start and operate normally.
- Define dependency/version compatibility explicitly and fail fast on incompatible runtime contracts.
- Keep classloading, native-image compatibility, configuration namespaces, and transitive dependencies under test.

The exact plugin packaging and registration mechanism must be selected only after validating the current Andalus plugin SPI and its lifecycle contract. Do not invent a parallel plugin loader in Numou AI.

## 2. Standalone service profile

The standalone profile packages Numou AI as its own deployable application/service.

Responsibilities:
- Own Numou AI application configuration, capability-pack enablement, AI-specific session/application state, and service health.
- Connect to Andalus through the published native gRPC contract/client where remote execution is needed.
- Connect to Numou domain services through their supported APIs/events.
- Scale independently from Andalus and from Numou domain services.

Rules:
- Keep the same application/core modules as the embedded profile.
- The deployable application is a composition root, not a second business-logic implementation.
- Use durable execution/session identifiers for long-running work; do not make a live stream the only record of progress.
- Use service identity plus validated delegated subject and tenant context.
- Apply deadlines, bounded payloads, backpressure, cancellation, idempotency, retries only for safe operations, and circuit breaking.
- Keep persistence limited to AI-owned state and rebuildable projections. Numou domain systems remain authoritative.

## 3. MCP interoperability profile

MCP is an adapter and interoperability boundary, not the canonical internal application API.

- Expose only explicitly approved Numou AI capabilities and schemas.
- Route MCP tool calls to the same application services used by embedded and gRPC modes.
- Re-authorize every invocation and validate domain invariants at the owning Numou service.
- Do not create separate MCP-specific business logic, permission logic, or shadow data stores.
- Treat tool descriptions, model output, and caller-supplied context as untrusted input.
- Apply per-tool risk classification, quotas, audit, approval, and tenant restrictions.

MCP may be enabled in the embedded or standalone profile, but it must remain independently optional.

## 4. Shared architecture

Keep the dependency direction:

```text
Numou domain APIs / events
          ^
          | authorized domain adapters
          |
Numou AI application services
  |       |        |
  |       |        +-- optional domain packs
  |       +----------- capability / context / policy / knowledge
  +------------------- shared contracts and use cases
          |
          +-- embedded Andalus adapter
          +-- remote Andalus gRPC adapter
          +-- optional MCP adapter
          +-- optional HTTP/API adapter
```

The embedded and remote Andalus adapters implement the same Numou AI-facing port. The MCP adapter invokes the same use cases. No adapter owns business rules.

## 5. Optional module and packaging model

Use a layered composition model; do not create one mandatory all-in-one artifact.

| Layer | Candidate responsibility | Optionality |
|---|---|---|
| Contracts | Stable Numou AI public contracts and capability descriptors | Required by integrations |
| Core | Use cases, orchestration of Numou AI application logic, domain-neutral abstractions | Required |
| Andalus SPI adapter | Embedded integration with Andalus extension points | Optional |
| Andalus gRPC adapter | Remote integration with Andalus gRPC APIs | Optional |
| MCP adapter | MCP server/client interoperability | Optional |
| API adapter | Numou AI HTTP or other public API | Optional |
| Runtime/app | Standalone composition root and deployable packaging | Optional |
| Capability packs | Finance, Commerce, CRM, Workforce, Supply Chain, Logistics, Identity/Security, Documents, Construction, etc. | Individually optional |

Candidate module names are not a mandate to create every artifact immediately. Keep modules together until they have a distinct dependency boundary, lifecycle, release need, or testable independent value.

### Dependency rules

- Core must not depend on Andalus transport implementations, MCP, or a specific Numou domain module.
- Capability packs depend on contracts and their owning Numou domain APIs, not on other packs' persistence or internals.
- Andalus adapters depend on public Andalus contracts only.
- MCP and gRPC adapters depend inward on application use cases; core never depends outward on transports.
- The standalone application composes selected packs and adapters.
- No domain pack is enabled merely because its artifact is present; enablement is explicit and policy-controlled.

## 6. Canonical context and authorization

Define one transport-neutral context model and explicit mappings for each adapter. At minimum, support:
- authenticated calling service identity;
- delegated human subject, when applicable;
- validated tenant identity;
- authorization-context reference or validated claims/scopes;
- correlation and trace identifiers;
- session and execution identifiers;
- idempotency key for mutations;
- locale/timezone where business behavior requires them;
- policy and capability version references.

Transport metadata is not proof of identity or permission. Authenticate the caller, validate delegated authority, and resolve current permissions at the receiving boundary. Never trust an agent role or prompt as an authorization grant.

## 7. Current Andalus integration evidence and implications

The current Andalus repository already contains meaningful integration surfaces. Numou AI must reuse and extend these rather than proposing a competing generic runtime API.

Observed in the inspected default branch:
- `api/andalus-sdk` exposes a public Java client and typed APIs, including `AndalusExecutionApi` for execution lifecycle state, transitions, checkpoints, and recovery.
- `api/andalus-api-grpc/src/main/proto/andalus_api.proto` defines project/session, code streaming, SDK/provider, and platform discovery services.
- `api/andalus-api-grpc/src/main/proto/andalus/operator/v1/operator.proto` defines operator services for plugin lifecycle, tools/capabilities, executions, sessions, sandbox, configuration, and diagnostics.
- The gRPC module contains implementations including `OperatorGrpcService`, `GrpcSdkService`, and other service adapters.
- `modules/tool/andalus-tool-mcp` is a substantial existing MCP integration module with server action, registry, lifecycle, transport, and test coverage.
- Andalus also has a runtime-level `AgentExecutionService`; the public SDK execution API and gRPC operator execution APIs should be mapped to the actual run/execute contract before Numou AI adds any missing RPC.

These findings update the earlier high-level proposal: Andalus already has more than a status/catalog-only gRPC surface. However, this inventory does not yet prove that every agent invocation, streaming, cancellation, checkpoint, approval, and delegated-identity use case is covered by a stable external gRPC contract. Confirm each operation against implementation, generated descriptors, tests, and compatibility policy before depending on it.

## 8. Recommended first delivery sequence

1. Complete the Andalus contract map: Java public APIs, plugin SPI, gRPC protobuf services and implementations, MCP server/client capabilities, auth/context mapping, lifecycle, and compatibility guarantees.
2. Define Numou AI's transport-neutral contracts and use-case ports. Keep them independent from Andalus implementation classes.
3. Build one minimal vertical slice in embedded mode using a public Andalus extension/API.
4. Run the same slice in standalone mode through the existing Andalus gRPC contract, adding upstream gRPC functionality only if the contract audit demonstrates a real gap.
5. Expose that same read-only capability through MCP and prove identical tenant filtering, authorization, and result semantics.
6. Add one governed write action only after re-authorization, idempotency, audit, and approval behavior are demonstrated.
7. Add further domain packs based on concrete use cases and independently verifiable value.

## 9. Acceptance criteria

- Embedded Numou AI is optional and does not change baseline Andalus startup when disabled.
- Embedded integration uses supported public extension/API contracts only.
- Standalone mode uses the same application use cases and does not fork business logic.
- gRPC calls use authenticated service identity and validated tenant/delegated-subject context.
- MCP, gRPC, and embedded paths produce equivalent authorization and domain outcomes.
- A disabled domain pack exposes no tools, agents, knowledge sources, or routes.
- No domain pack writes directly to another domain's persistence.
- Long-running executions remain observable and recoverable after client disconnect.
- Compatibility tests cover supported Andalus versions and contract evolution.
- Performance benchmarks compare embedded and remote modes using representative payloads and workloads; no unmeasured latency claim is made.
