# Andalus Integration Contract Audit (M0.2)

## Status

Audit of the inspected `andalus-ai/andalus` default branch. This document records source-level observations and integration implications for Numou AI. It is not a claim that the full Andalus build or all runtime tests were executed.

## Executive decision

Numou AI should support two first-party Andalus integration modes:

1. **Embedded adapter:** optional integration using stable, published Andalus Java APIs and a supported extension/plugin contract.
2. **Remote adapter:** optional integration using Andalus's published gRPC contracts.

MCP remains a separately optional interoperability adapter. It is not a replacement for the embedded plugin contract or the native gRPC integration.

Do not implement a Numou AI plugin loader, generic agent runtime, generic tool registry, or competing Andalus execution API.

## 1. Verified integration surfaces

### 1.1 Public Java SDK

Inspected:
- `api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusClient.java`
- `api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusExecutionApi.java`

Observations:
- `AndalusClient` is documented as the public SDK entry point and groups APIs by concern.
- `AndalusExecutionApi` exposes execution state lookup, state transitions, checkpoint save/read/list, recovery assessment, recovery planning, and recovery execution.
- The API is typed Java and is a plausible embedded integration surface, but the inspected class alone does not prove it exposes the full agent invocation and streaming lifecycle needed by Numou AI.

Decision:
- Prefer the published SDK when its public contract covers the needed use case.
- Do not instantiate internal runtime implementation classes from Numou AI.
- Audit SDK artifact publication, stability guarantees, constructor/factory availability, lifecycle ownership, and transitive dependencies before coding the adapter.

### 1.2 General plugin runtime

Inspected:
- `runtime/andalus-runtime/src/main/java/tech/kayys/andalus/plugin/DefaultManifest.java`
- `runtime/andalus-runtime/src/main/java/tech/kayys/andalus/plugin/DefaultPluginWrapper.java`
- `runtime/andalus-runtime/src/main/java/tech/kayys/andalus/plugin/PluginClassLoader.java`
- `runtime/andalus-runtime/src/main/java/tech/kayys/andalus/plugin/ManifestExample.java`

Observed design elements:
- A manifest model contains identity, name/version, main class, dependencies, provided/required capabilities, permissions, configuration, authorship, metadata, status, and location.
- The plugin wrapper exposes plugin identity, manifest, classloader, extensions, state, initialize/start/stop lifecycle methods.
- The classloader is intended to isolate plugin classes and uses URL-based loading.
- The manifest example documents dependency/capability/permission/configuration declarations and serialization formats.

Important gaps and risks:
- The inspected wrapper's `start()` changes state but does not visibly invoke a distinct extension start hook; initialization and shutdown invoke extension lifecycle methods.
- The wrapper's simple constructor creates a manifest and uses the thread context classloader; its path argument is not used in the visible constructor body.
- The classloader documentation describes a child-first model and security/isolation guarantees that must not be accepted as proof of sandboxing. A Java classloader is not a security boundary for untrusted code.
- The classloader's documented core package allowlist still references legacy `io.andalus.*` names while current imports use `tech.kayys.andalus.*`. Verify and correct delegation rules before relying on isolation.
- The actual `tech.kayys.andalus.spi.plugin` API source was not located in the inspected repository tree results. Its ownership, artifact, compatibility contract, and exact lifecycle semantics remain to be confirmed.
- Manifest declarations do not by themselves prove dependency resolution, signature verification, capability enforcement, or safe unload behavior.

Decision:
- Treat the current plugin runtime as a candidate integration surface, not yet a production-ready contract for Numou AI.
- Before implementing an embedded Numou AI plugin, verify plugin manager implementation, SPI artifact and public interfaces, manifest parsing/validation, extension lifecycle, dependency resolver, classloader tests, unload/resource cleanup, and permission enforcement.
- Do not execute third-party or untrusted plugin code in-process on the assumption that classloader isolation provides a sandbox.

### 1.3 Andalus extension mechanisms are currently heterogeneous

Observed examples:
- Provider plugins use Java `META-INF/services` registrations for `tech.kayys.gollek.spi.provider.LLMProvider`.
- Tool modules use service registration for `tech.kayys.andalus.tools.spi.Tool`.
- Several runtime modules register `NodeProvider` through `META-INF/services`.
- Guardrail detector plugins are discovered through CDI `Instance<GuardrailDetectorPlugin>` in `GuardrailPluginRegistry`.

Implication:
- Andalus has multiple working extension patterns, but this audit does not establish a single universal extension mechanism for arbitrary Numou AI modules.
- A Numou AI finance/commerce/workforce capability pack should not be represented as a low-level provider plugin merely to reuse the word "plugin".
- Use the appropriate Andalus extension point only for the integration concern it owns. Keep Numou AI domain-pack lifecycle and enablement in Numou AI unless Andalus has a suitable stable capability-pack SPI.

### 1.4 gRPC operator control plane

Inspected:
- `api/andalus-api-grpc/src/main/proto/andalus/operator/v1/operator.proto`
- `api/andalus-api-grpc/src/main/java/tech/kayys/andalus/api/grpc/operator/OperatorGrpcService.java`
- `api/andalus-api-grpc/src/main/java/tech/kayys/andalus/api/grpc/operator/OperatorGrpcContextResolver.java`
- `runtime/andalus-sandbox/src/main/java/tech/kayys/andalus/operator/runtime/plugin/DefaultPluginOperatorService.java`
- `runtime/andalus-sandbox/src/main/java/tech/kayys/andalus/operator/runtime/execution/DefaultExecutionOperatorService.java`

Observed:
- `OperatorService` defines plugin list/inspect/enable/disable/unload, tool and capability discovery, execution listing/inspection/pause/resume/cancel, sessions, sandbox, configuration, and diagnostics operations.
- `OperatorGrpcService` delegates to operator SPI services rather than implementing all operations directly.
- `OperatorGrpcContextResolver` derives user identity, tenant, roles, and permissions from Quarkus `SecurityIdentity`, not from caller-controlled identity attributes in the protobuf context. It filters sensitive identity keys from arbitrary attributes.
- Operator services have explicit authorization interfaces and deny-all defaults in the inspected constructors.
- Execution listing and inspection apply tenant filtering in the inspected service implementation.

Implications:
- This is a useful administrative/control-plane API for operating the Andalus runtime.
- Do not confuse plugin administration or execution control with the full application-level agent invocation contract.
- Operator methods should be called with an authenticated principal and appropriate platform permissions; they are not automatically appropriate as end-user business APIs.
- The context resolver's tenant and permission attributes depend on trusted identity-provider configuration. Confirm authentication configuration, tenant resolution, role/permission mapping, and authorization wiring in the deployable application.
- Do not pass arbitrary Numou end-user tenant/actor identity as plain protobuf attributes and treat it as trusted delegated authority.

### 1.5 MCP implementation

Inspected:
- `modules/tool/andalus-tool-mcp/pom.xml`
- MCP module source tree, including server action execution, registry, lifecycle, transport, and tests.

Observations:
- Andalus has a substantial MCP module rather than only a placeholder.
- The module is an optional Maven module with a dependency on the Andalus tool API and Quarkus Arc/scheduler.
- The inspected file inventory includes server endpoints, action execution policies, registries, lifecycle, and tests.

Remaining audit:
- Determine which MCP server/client capabilities are intended as stable public APIs.
- Verify how MCP tool calls reach the same authorization and domain application services as native calls.
- Verify tenant/delegated identity propagation and per-tool authorization behavior.
- Do not expose Numou AI business tools until these controls are demonstrated.

## 2. Contract coverage matrix

| Requirement | Existing evidence | Assessment for Numou AI |
|---|---|---|
| Embedded Java entry point | Public `AndalusClient` and typed APIs | Candidate; verify stable artifact/factory and needed invocation API |
| Execution lifecycle state/checkpoint/recovery | `AndalusExecutionApi` | Partial evidence; not proof of complete agent execution API |
| Plugin manifest | `DefaultManifest` | Exists; production validation and compatibility need audit |
| Plugin initialize/start/stop | `DefaultPluginWrapper` | Partial; lifecycle semantics and start hook need clarification |
| Dynamic classloading | `PluginClassLoader` | Exists; stale package documentation and security assumptions need review |
| Universal capability-pack SPI | Multiple heterogeneous extension mechanisms | Not established |
| Plugin administration over gRPC | `OperatorService` protobuf + implementation | Present for control-plane operations |
| Agent invocation over gRPC | Existing `CodeService`, SDK/session APIs, operator execution control | Exact general-purpose contract not yet established |
| Streaming and cancellation | Code streaming; execution cancel/control operations | Partial; reconcile semantics and durable event contract |
| Authenticated gRPC context | `SecurityIdentity` resolver | Present in operator adapter; deployment and delegated identity mapping need verification |
| Tenant filtering | Execution operator service filters by context tenant | Partial; test all resource types and fail-closed behavior |
| MCP server | `andalus-tool-mcp` module | Present; public API and security parity need verification |
| Version compatibility | Maven module versions visible | No complete compatibility matrix verified |
| Artifact publication | Not audited in this milestone | Unknown |
| Embedded plugin sandboxing | Classloader exists | Not established; in-process plugins are trusted code |

## 3. Embedded Numou AI plugin recommendation

Do not implement a bespoke plugin framework in Numou AI.

Preferred integration order:
1. Use a stable Andalus Java SDK/API for direct embedded access.
2. If Numou AI needs lifecycle registration, integrate through a stable Andalus extension SPI after its exact public contract is confirmed.
3. If the current general plugin SPI is incomplete or unsafe for this use case, propose a focused upstream Andalus improvement rather than adding a parallel loader to Numou AI.
4. Package Numou AI capability packs as ordinary optional modules/artifacts; use a host composition mechanism to enable them. Do not require every pack to be dynamically hot-loaded.

Suggested logical adapter:
- `numou-ai-andalus-embedded`: maps Numou AI ports/use cases to supported Andalus public APIs.
- Optional host integration artifact, only if required by the actual Andalus extension SPI.
- No direct dependency from Numou AI core or domain packs to Andalus runtime internals.

## 4. Remote gRPC recommendation

Use the existing gRPC operator API for runtime administration only where its semantics fit. Do not use it as a substitute for a user-facing agent execution API.

Before building `numou-ai-andalus-grpc`, finish a method-level mapping for:
- start/invoke agent execution;
- observe execution status;
- stream events/progress;
- cancel/pause/resume;
- checkpoint and recovery;
- session creation and association;
- approvals/HITL;
- authenticated service identity and delegated user identity;
- tenant validation;
- idempotency and durable request semantics.

Where a capability is missing, decide whether it belongs in an existing Andalus service, a new additive gRPC service, or a Numou AI-owned API. Generic agent runtime contracts belong upstream in Andalus; Numou business intelligence contracts belong in Numou AI.

## 5. Security and tenant requirements

- Authenticate the calling service using the deployment's supported workload identity mechanism.
- Validate delegated subject and tenant claims through a trusted identity boundary.
- Never treat protobuf attributes, MCP arguments, prompt instructions, or agent metadata as proof of authorization.
- Re-authorize every business tool/action against current Numou security policy and resource ownership.
- Keep operator/platform permissions distinct from Numou business permissions.
- Fail closed when tenant context or delegated authority is missing for tenant-scoped operations.
- Enforce idempotency for mutations and durable audit at the owning Numou domain service.
- Treat embedded plugins as trusted in-process code; isolate untrusted code out of process.

## 6. Compatibility and packaging checklist

Still to verify before implementation:
- Published coordinates and release cadence for Andalus SDK, SPI, plugin API, gRPC contracts, and MCP module.
- Whether the public SDK and SPI artifacts are stable and independently consumable.
- Compatibility policy across Andalus versions and generated protobuf clients.
- Dependency convergence and classpath compatibility for Quarkus/CDI extensions.
- Whether optional modules can be omitted without triggering missing-bean startup failures.
- Plugin lifecycle cleanup, classloader close, thread/context cleanup, and redeploy behavior.
- Native image support if required.
- Contract tests against a real embedded host and a real gRPC server.

## 7. Next actions

### M0.2 remaining audit
1. Locate and inspect the actual published `andalus-spi` and plugin API source/artifacts, including `PluginManager`, `Plugin`, `Manifest`, `Extension`, and dependency/capability types.
2. Trace plugin loading from discovery through validation, dependency resolution, initialization, activation, disable/unload, and classloader cleanup.
3. Inspect agent invocation service and public Framework/Runtime APIs; map them to gRPC methods and tests.
4. Inspect MCP public API and security context propagation.
5. Verify Maven publishing and supported version compatibility.

### M0.3 contract design
After M0.2 is complete, define Numou AI's transport-neutral ports and capability contracts. Then implement a read-only vertical slice through embedded and remote paths before adding write actions.

## Scope note

This is a repository source inspection and architecture audit. No Andalus source code was modified by this milestone, and no Maven build or test suite was run as part of this audit.
