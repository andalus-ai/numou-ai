# M0.3 — Numou AI Core Contract Design

## 1. Status and intent

This document turns the M0.3 transport-neutral contract baseline into an implementation-oriented design. It defines logical contracts and dependency rules; it is not a claim that Java modules or adapters have been implemented.

The first implementation must be a small read-only vertical slice. Do not create all candidate Maven artifacts before the first contract and dependency tests prove the boundaries.

## 2. Non-negotiable ownership

| Concern | Owner |
|---|---|
| Generic agent execution, model/provider routing, runtime lifecycle, generic memory/RAG, generic tool execution, MCP protocol infrastructure, generic HITL and observability | Andalus |
| Business records, domain invariants, transactions, business authorization, tenant authority, final validation and mutation | Numou capability services |
| Domain-specific agents, capability manifests, business context mapping, AI-facing policy mapping, provenance and cross-domain intelligence | Numou AI |

Numou AI may coordinate a business task, but it must not become a second agent runtime or a shadow business system of record.

## 3. Logical module map and dependency direction

These names describe logical modules. Split them into independently released artifacts only when a stable dependency or lifecycle boundary is demonstrated.

| Logical module | Main contracts / responsibility | Depends on |
|---|---|---|
| `numou-ai-contracts` | IDs, validated context, capability descriptors, operation schemas, execution outcomes, provenance and errors | Java platform only |
| `numou-ai-core` | Application use cases and ports; capability orchestration; no transport or runtime implementation | contracts |
| `numou-ai-capability` | Capability manifest validation, registration, discovery and enablement | contracts |
| `numou-ai-context` | Tenant-scoped context assembly, source provenance and freshness | contracts; domain read ports |
| `numou-ai-policy` | AI risk classification and approval requirement mapping | contracts |
| `numou-ai-tools` | Numou-specific tool definitions and application adapters | contracts, core, domain public APIs |
| `numou-ai-andalus` | Embedded adapter to supported Andalus Java APIs/SPI | core contracts, published Andalus APIs |
| `numou-ai-andalus-grpc` | Remote adapter to supported Andalus gRPC data-plane API | core contracts, generated public gRPC client |
| `numou-ai-mcp` | Optional MCP ingress/egress adapter | core application ports, supported MCP API |
| `numou-ai-app` | Standalone composition root and runtime configuration | selected modules only |
| `numou-ai-{domain}` | Independently optional domain pack (finance, commerce, CRM, etc.) | contracts, core ports, that domain's public APIs |

Rules:
- Contracts must not depend on Quarkus, CDI, gRPC, MCP SDKs, Andalus internals, or Numou domain implementation artifacts.
- Core must not depend on transport adapters.
- Domain packs must not depend on each other's implementation or persistence.
- Andalus adapters must not depend on Numou domain persistence.
- MCP must call the same application use cases as other adapters.
- App composition is the only place that selects and wires optional modules.
- Avoid circular dependencies. If two packs need shared semantics, extract a genuinely domain-neutral contract into the appropriate owner rather than making one pack depend on the other.
- Optional means absent modules do not cause class-loading failures, missing-bean failures, or startup failures.

## 4. Core identifiers and value objects

Use opaque, validated identifiers rather than passing database entities across boundaries.

Conceptual types:
- `TenantId`
- `SubjectId`
- `ServicePrincipalId`
- `SessionId`
- `ExecutionId`
- `CapabilityId`
- `OperationId`
- `ContractVersion`
- `CorrelationId`
- `IdempotencyKey`
- `EventCursor`
- `SourceReference`

Identifiers must be nonblank, bounded, and validated at ingress. Do not assume IDs from different domains share the same format. Do not embed secrets, personal data, or authorization claims inside identifiers.

## 5. Validated request context

Every application use case receives a server-created `RequestContext`. It is not a DTO copied directly from user input.

Required or conditionally required attributes:
- authenticated calling service principal;
- delegated subject, where the operation is performed on behalf of a human;
- tenant, mandatory for tenant-scoped operations;
- trusted authorization-context reference;
- correlation ID and trace context;
- session and execution IDs where applicable;
- idempotency key for retryable mutations/submissions;
- locale/time zone for presentation or business interpretation;
- contract version.

The transport adapter authenticates the caller and resolves identity/tenant through trusted Numou identity and tenancy integration. The core receives a validated context and must not elevate its trust level.

Invariants:
1. No tenant fallback or global tenant for tenant-scoped requests.
2. Caller-supplied subject, tenant, roles, permissions and service identity are not trusted.
3. Keep authenticated caller and delegated subject distinct in audit.
4. Do not store bearer tokens or credentials in context, prompts, checkpoints, or logs.
5. Re-evaluate permissions at action time; context authorization references are not permanent grants.
6. Context propagated to async consumers/checkpoints must have integrity protection and a defined expiry/revalidation policy.

## 6. Capability manifest

A manifest is declarative metadata, not a permission grant.

Minimum fields:
- `capabilityId`, `moduleId`, `domain`, `contractVersion`;
- display name and description;
- owner/repository and artifact release;
- required and optional capability dependencies with version ranges;
- provided agent definitions and operation descriptors;
- data classifications and declared scopes;
- required permission identifiers per operation;
- operation risk and side-effect classification;
- approval policy reference;
- configuration schema and secret references (never secret values);
- enabled/disabled state and health status.

Registration validation:
- IDs and versions are valid and unique.
- Required dependencies are present and compatible.
- Optional dependencies do not prevent startup when absent.
- No dependency cycle exists.
- Every operation has input/output schemas and risk metadata.
- Disabled packs contribute no agents, tools, knowledge sources or routes.
- Manifest registration does not bypass per-request authorization.

Do not make a dynamic in-process classloader mandatory for domain-pack composition. Prefer ordinary dependency injection/composition for trusted first-party modules. Dynamic loading is a separate lifecycle/security feature.

## 7. Operation and tool descriptor

Each business operation is declared independently of Andalus tool execution.

Fields:
- `operationId` and `contractVersion`;
- `kind`: READ, PROPOSE or EXECUTE;
- input/output schema identifiers and schema versions;
- owning Numou domain and public API;
- required permissions and resource scope;
- data classification;
- declared side effects;
- risk class and approval policy;
- timeout and retry classification;
- idempotency scope/requirement;
- audit and provenance requirements.

Semantic rules:
- READ must be side-effect free.
- PROPOSE creates a proposal/preview only; it must not execute the proposed change.
- EXECUTE requires current authorization and domain validation. High-impact operations additionally require policy-mandated approval.
- The domain service remains responsible for the final invariant check and transaction.
- A model-generated statement that the user approved an action is never an approval record.

## 8. Application ports

The core exposes narrow ports, not generic reflection or arbitrary method invocation.

### Execution port

Conceptual methods:
- `submit(ExecutionRequest, RequestContext) -> SubmissionResult`
- `get(ExecutionId, RequestContext) -> ExecutionSnapshot`
- `events(ExecutionId, EventCursor, RequestContext) -> EventPage`
- `cancel(ExecutionId, RequestContext) -> CancellationResult`
- `resume(ExecutionId, RequestContext) -> ExecutionSnapshot`

Approval is deliberately a separate port/use case. An approval decision must be recorded by the authorized approval owner; resume cannot manufacture approval.

The execution port is implemented by an Andalus adapter. It does not implement planning, model routing, agent loops or a generic execution engine.

### Capability registry port

- register/validate a pack manifest at composition/startup;
- list enabled capabilities visible to the current deployment;
- resolve an operation descriptor by stable ID and version;
- report compatibility and health.

Discovery is not authorization. The application must filter and authorize operations for the current caller and resource scope.

### Context source ports

- retrieve bounded domain facts from authorized Numou public APIs;
- attach source reference, tenant scope, observed time and freshness;
- distinguish source facts from derived/inferred summaries;
- never query domain databases directly.

### Policy and approval ports

- evaluate AI-specific risk and approval requirements;
- request and retrieve approval through the owning approved mechanism;
- preserve decision reference and audit provenance.

Numou AI policy mapping does not replace Numou Security's final authorization.

### Domain operation port

Each domain pack calls a typed domain-specific public API adapter. Do not create one unrestricted generic `execute(String operation, Map arguments)` API for business writes.

## 9. Execution request and lifecycle semantics

A request contains:
- agent/capability ID and version;
- bounded typed input;
- optional session reference;
- idempotency key for retryable submission;
- correlation/trace references;
- resource limits and response mode;
- contract version.

The server derives authenticated service identity from transport credentials. Delegated subject and tenant are validated through trusted identity exchange or a signed authorization-context reference. Plain request attributes do not prove identity.

Submission outcomes:
- ACCEPTED: durable execution created and an execution ID returned.
- DUPLICATE: the idempotency key already identifies an existing equivalent request; return the existing execution ID.
- REJECTED: invalid, incompatible, unauthorized or policy-denied.
- PENDING_APPROVAL: waiting for a separately recorded approval decision.
- FAILED: typed submission failure; do not leak internal exception details.

Normalized execution states:
- QUEUED, RUNNING, WAITING_FOR_APPROVAL;
- PAUSE_REQUESTED, PAUSED;
- CANCEL_REQUESTED, CANCELLED;
- SUCCEEDED, FAILED, EXPIRED, RECOVERY_REQUIRED.

Adapters map only verified upstream states. Unsupported transitions return typed errors; never silently claim success.

## 10. Event and streaming semantics

A stream is a delivery mechanism; durable execution state is the source of truth.

Each event has:
- execution ID;
- monotonically increasing sequence within that execution;
- event schema version and event type;
- occurred-at timestamp;
- bounded, typed payload;
- optional source/provenance reference;
- terminal marker where applicable.

Requirements:
- clients can reconnect from a cursor;
- duplicate delivery is detectable;
- ordering guarantees are documented;
- terminal state is queryable after stream closure;
- slow consumers apply backpressure or bounded buffering;
- cancellation of a stream does not implicitly cancel the durable execution;
- retention and replay limits are explicit.

Do not persist raw chain-of-thought. Store only approved operational events, tool outcomes, policy decisions, provenance and user-visible summaries required for audit/debugging.

## 11. Error model

Return stable, safe error codes, not raw exception text.

Initial categories:
- INVALID_ARGUMENT
- UNAUTHENTICATED
- FORBIDDEN
- TENANT_CONTEXT_REQUIRED
- RESOURCE_NOT_FOUND
- CAPABILITY_DISABLED
- CONTRACT_VERSION_UNSUPPORTED
- IDEMPOTENCY_CONFLICT
- APPROVAL_REQUIRED
- APPROVAL_REJECTED
- RATE_LIMITED
- DEADLINE_EXCEEDED
- CANCELLED
- UPSTREAM_UNAVAILABLE
- UPSTREAM_CONTRACT_UNSUPPORTED
- DOMAIN_VALIDATION_FAILED
- INTERNAL_ERROR

Errors include correlation ID, retryability classification and safe user-facing message. Internal diagnostics remain in protected logs/traces with sensitive-data redaction.

## 12. Adapter mapping

| Adapter | Role | Prohibited shortcut |
|---|---|---|
| Embedded Andalus | Implements execution port using stable public Java API/SPI | Reach into private CDI beans or create a second runtime |
| Remote Andalus gRPC | Implements execution port over a dedicated public agent-run data-plane API | Reuse Operator admin RPCs as end-user invocation |
| MCP | Exposes selected capability operations through shared use cases | Duplicate business rules or trust tool arguments for identity |
| Domain adapter | Calls owning Numou public APIs/events | Direct database access or cross-domain persistence |
| Standalone app | Composes enabled modules and adapters | Own a second copy of domain logic |

The current M0.2 audit does not establish that Andalus already has the dedicated agent-run gRPC data-plane contract described here. If absent, add it upstream in Andalus. Do not invent a competing runtime in Numou AI.

## 13. First implementation slice

Implement only a read-only capability query:
1. Choose one Numou domain API and verify its tenant/auth contract.
2. Register one capability manifest.
3. Resolve a validated request context.
4. Invoke a read-only domain adapter.
5. Execute the same bounded agent request through a verified Andalus public execution API.
6. Expose the operation through one optional adapter (embedded first if public API is usable).
7. Add remote and MCP parity only after their upstream contracts are verified.

No business write, payment, posting, identity change or access-control command is part of this first slice.

## 14. Acceptance criteria

- Contracts compile without Quarkus, gRPC, MCP or Andalus implementation dependencies.
- Core compiles without any domain pack or transport adapter.
- Each domain pack can be omitted independently.
- No module has a dependency cycle.
- Missing tenant fails closed for tenant-scoped use cases.
- Caller-controlled identity/permission fields cannot elevate authority.
- Disabled capability contributes no agent, operation or route.
- READ/PROPOSE/EXECUTE semantics are enforced and tested.
- Execution submission has stable idempotency semantics.
- Event cursors and terminal execution state are durable and testable.
- Adapters preserve error semantics and do not bypass authorization.
- Tests cover authorization denial, tenant isolation, duplicate submission, unsupported versions, timeouts, cancellation and partial upstream failure.

## 15. Work deliberately deferred

- Choosing a concrete first Numou domain pack before inspecting its current API and tests.
- Selecting Java/Quarkus/Maven versions and artifact split until Andalus and Numou AI release compatibility is verified.
- Dynamic hot-loading of third-party code.
- General-purpose agent orchestration, model routing, memory, vector search, workflow or MCP server implementation in Numou AI.
- Consequential business writes.
