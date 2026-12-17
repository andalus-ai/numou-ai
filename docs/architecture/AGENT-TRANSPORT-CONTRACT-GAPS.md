# Agent Invocation and Transport Contract Gap Analysis (M0.2)

## Scope

This is a source-level follow-up to `ANDALUS-INTEGRATION-AUDIT.md`. It maps the inspected public REST, SDK, and Protobuf surfaces to the needs of Numou AI. It does not claim a complete repository build or test run.

## Executive conclusion

Andalus has a usable agent invocation entry point in its REST API, a Java SDK facade, gRPC streaming APIs, an operator control plane, and a mature MCP module. However, the inspected surfaces are not yet a single coherent public agent-execution contract that Numou AI can consume in both embedded and remote deployments without adapter-specific assumptions.

The most important gaps are:
1. The Java SDK facade does not yet provide a complete construction/lifecycle contract for execution APIs; some API fields are nullable and are populated by setters.
2. The REST agent endpoint has a useful trusted-identity boundary, but its `/stream` endpoint explicitly emits the completed response rather than incremental token/event streaming.
3. The generic gRPC `CodeService` streams code chunks, but its request model is project/session/code-generation oriented, not a typed, domain-neutral agent-run contract.
4. The gRPC `OperatorService` is primarily an administrative control plane: inspect/list/pause/resume/cancel/retry. It is not a general agent invocation API.
5. The operator request context contains correlation/request IDs and arbitrary attributes, while the server-side resolver obtains the authenticated principal from Quarkus `SecurityIdentity`. Do not treat protobuf context attributes as delegated authorization claims.
6. The current SDK Maven artifact is built from a parent version line that must be reconciled with other runtime module POMs before publishing a supported compatibility matrix.

## 1. REST agent invocation

Inspected `api/andalus-api-rest/src/main/java/tech/kayys/andalus/api/rest/AgentResource.java`.

### What exists
- `POST /api/v1/agents/run` calls the backend-agnostic `AgentClient.execute(...)`.
- `POST /api/v1/agents/stream` returns an SSE response.
- Skill list/detail and health endpoints are available.
- The request includes prompt, strategy, skills, max steps, timeout, tenant/user fields, session/model identifiers, context, and agent ID.
- The trusted request mapper derives authenticated subject from Quarkus `SecurityIdentity`.
- Authenticated requests require a trusted `tenantId` identity attribute.
- Roles and concrete permissions are derived from identity attributes.
- Caller-supplied tenant/user/roles/permissions/principal fields are stripped from free-form context and replaced with trusted identity values.

### Important limitation
The source comment explicitly states that the current execution contract exposes completion-stage results, not incremental token events. The `/stream` route converts the completed result to one SSE item. It is not token streaming or a durable execution-event stream.

### Numou AI implication
- REST is evidence of a useful trusted invocation boundary and a potential compatibility adapter.
- Do not treat the current SSE route as a streaming runtime contract.
- The transport-neutral execution contract should distinguish request accepted, execution started, progress/event stream, final result, cancellation, and durable status lookup.
- Preserve the identity derivation and sanitization pattern in every transport adapter.

## 2. Java SDK

Inspected:
- `api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusClient.java`
- `api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusExecutionApi.java`
- `api/andalus-sdk/pom.xml`

### What exists
- `AndalusClient` is a Java facade for provider, model, inference, project, session, execution, sandbox, and artifact concerns.
- It is created from an `AndalusAgent` and workspace path.
- It owns a `ProjectStore` and exposes typed concern APIs.
- `AndalusExecutionApi` provides execution lookup/state/checkpoint/recovery operations.

### Integration concerns
- In the inspected client source, `executions()`, `sandboxes()`, and `artifacts()` can return null until explicitly populated through setters.
- The public factory does not show how those optional APIs are wired or whether the client owns the lifecycle of their dependencies.
- `close()` currently contains only a placeholder comment.
- The SDK artifact POM depends on internal Andalus artifacts and an AQLI SDK snapshot coordinate. Publication and transitive dependency availability must be validated before an external Numou AI build can consume it.
- The inspected facade is a local Java API, not a remote gRPC client facade.

### Recommendation
Before Numou AI implements an embedded adapter, Andalus should provide a well-defined factory/builder and lifecycle contract with non-null availability semantics (or explicit `Optional`/capability discovery), documented ownership, and integration tests. Numou AI must not use setters to wire private runtime implementation classes itself.

## 3. gRPC contract mapping

Inspected:
- `api/andalus-api-grpc/src/main/proto/andalus_api.proto`
- `api/andalus-api-grpc/src/main/proto/andalus/operator/v1/operator.proto`

| Need | Existing gRPC evidence | Gap / decision |
|---|---|---|
| Invoke a configured agent | `CodeService.Generate`, `CodeService.StreamCode` | Code/project oriented; not a canonical typed agent-run request |
| Stream output | `CodeService.StreamCode`, `SdkService.SdkStream` | Chunk stream exists; execution event semantics, sequence guarantees, terminal states and resume behavior need definition |
| Create/manage sessions | `SessionService`, `ProjectService` | Existing project-oriented session semantics; map to agent session before reuse |
| Read execution state | `OperatorService.GetExecution` | Administrative execution summary; may not expose full result/context |
| Pause/resume/cancel/retry | `OperatorService` | Control-plane actions exist; caller authorization and state semantics need contract tests |
| Discover tools/capabilities | `OperatorService.ListTools/ListCapabilities...` | Admin/runtime catalog; not automatically a tenant-filtered agent tool manifest |
| Plugin lifecycle | `OperatorService.ListPlugins/EnablePlugin/DisablePlugin/UnloadPlugin` | Administrative only; never expose to ordinary business agents |
| Tenant and actor delegation | `OperatorRequestContext.attributes` | Caller attributes are not identity proof; trusted principal is resolved server-side |
| Idempotent start | No general agent-run idempotency field in inspected CodeRequest | Define before remote agent execution is used for mutations |
| Durable event replay | No explicit general run-event cursor/replay contract in inspected proto excerpts | Define only if required by actual runtime event ledger |

### Critical distinction
Keep the Operator API as a platform administration/control-plane interface. A future agent invocation API should be a separate application/data-plane contract with narrow operations and a validated execution context.

## 4. Embedded versus remote integration decision

### Embedded
- Use Andalus public Java APIs only.
- Do not instantiate internal CDI beans from Numou AI.
- Require a supported construction and lifecycle API for agent execution, tool registration, and runtime context.
- Keep Numou AI as an optional host integration; baseline Andalus must work with it absent.

### Remote
- Use an authenticated gRPC client against a dedicated agent-run contract when available.
- Do not use the Operator control plane as a shortcut for end-user agent invocation.
- Until the dedicated gRPC contract exists, a secured REST invocation adapter may be used for a limited vertical slice if the API contract and auth model are documented; do not mislabel it as native gRPC parity.
- Do not build a second general agent runtime in Numou AI.

### MCP
- MCP is an adapter for external interoperability.
- Tool invocation must call the same Numou AI application use cases and Numou domain services.
- MCP authentication identity and tenant scope must be established by the MCP server's trusted authentication boundary, not by tool arguments or arbitrary context maps.

## 5. Contract proposal for an upstream Andalus agent-run API

This is a design proposal, not an instruction to add every RPC immediately.

A narrow first version should cover:

- `StartAgentRun`: submit a typed run request and return durable `run_id`, accepted status, and correlation ID.
- `GetAgentRun`: retrieve status and a bounded result summary by run ID.
- `StreamAgentRunEvents`: server-stream ordered events from a cursor/sequence, with explicit terminal event.
- `CancelAgentRun`: request cancellation with a typed outcome.
- `ListAgentCapabilities`: discover only capabilities available to the authenticated caller/tenant, or use a separately authorized catalog endpoint.

A run request should contain:
- agent/capability identifier and contract version;
- input payload or bounded structured input;
- session reference if applicable;
- idempotency key for safe request deduplication;
- correlation/trace reference;
- requested response mode and resource limits.

The server must derive authenticated service identity from the transport security context. Delegated subject and tenant must be validated through a trusted token/exchange or signed authorization-context reference. Do not trust arbitrary request fields.

Execution events should have stable run ID, monotonic sequence, event type, timestamp, schema version, bounded payload, and explicit terminal state. A reconnecting client should be able to resume from a cursor or query durable status.

## 6. Version and packaging warning

The inspected root `pom.xml` declares parent version `0.0.1` and Java release 25 / Quarkus 4.0.2. The inspected `runtime/andalus-runtime/pom.xml` declares parent version `1.0.0-SNAPSHOT` and is not listed among the root reactor modules shown in the inspected parent POM. This indicates version-line or module integration drift that must be resolved before promising a single consumable SDK/plugin compatibility line.

The SDK POM uses `${project.version}` for several Andalus artifacts and a snapshot AQLI SDK dependency. Confirm all required artifacts are published and mutually compatible. Do not pin Numou AI to a guessed version based only on the SDK POM.

## 7. Required upstream Andalus work before full Numou AI adapter

1. Stabilize the public SDK factory and lifecycle; remove nullable partially initialized API accessors or document capability discovery explicitly.
2. Publish a supported embedded agent execution API that does not require Numou AI to reach into internal CDI beans.
3. Define a dedicated gRPC agent-run application contract rather than overloading CodeService or OperatorService.
4. Specify durable run status, event sequencing/replay, cancellation, deadlines, and idempotency semantics.
5. Define trusted tenant/delegated-subject propagation for gRPC using authenticated workload identity plus validated delegated authorization context.
6. Reconcile Maven parent/module version drift and publish an explicit SDK/SPI/gRPC compatibility matrix.
7. Add contract tests proving equivalent authorization and execution outcomes for embedded and remote adapters.

## 8. Safe first vertical slice

Start with a read-only capability, such as a scoped Numou AI knowledge/catalog query:
1. Invoke through embedded Andalus Java integration.
2. Invoke through a secured remote adapter.
3. Invoke the same capability through MCP.
4. Verify tenant filtering, identity propagation, authorization, audit metadata, and equivalent results.
5. Only then add a write action requiring idempotency, approval, and durable audit.

## Scope and confidence

This is a source-level contract mapping based on the inspected files above. It is not a claim that the complete Andalus repository builds, that all gRPC implementations are wired in a deployable profile, or that Maven artifacts are published and consumable. Those require CI/build and release evidence.
