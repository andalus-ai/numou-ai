# Numou AI Integration Contracts (M0.3)

## 1. Purpose and status

This document defines the first transport-neutral contract baseline for Numou AI. It is the shared semantic contract for embedded Andalus integration, remote gRPC, MCP interoperability, and future HTTP adapters.

It is a design contract, not an implemented API or a claim that current Andalus endpoints already support every operation. The M0.2 audit found that the legacy Andalus `CodeService` is not a suitable production invocation contract and that the operator gRPC API is a control plane. Any missing generic execution API is an upstream Andalus gap, not a reason to duplicate the agent runtime in Numou AI.

## 2. Contract principles

1. **Transport-neutral core:** application use cases must not depend on gRPC, MCP, HTTP, CDI, or Andalus runtime implementation classes.
2. **One semantic path:** embedded, gRPC, MCP, and HTTP adapters call the same Numou AI application services.
3. **Numou owns business truth:** domain APIs remain authoritative for records, authorization, validation, and mutations.
4. **Andalus owns generic execution:** Numou AI submits execution intent to supported Andalus APIs; it does not implement an agent engine.
5. **Optional capability packs:** a deployment enables only the domain packs it needs.
6. **Least authority:** capability discovery does not grant permission; every read and action is authorized independently.
7. **Durable lifecycle:** accepted asynchronous work has a durable execution identity and queryable state. A live stream is only a delivery channel.
8. **Versioned compatibility:** public contracts carry explicit contract versions and compatibility rules.

## 3. Logical module boundaries

| Logical module | Owns | Must not own |
|---|---|---|
| `numou-ai-contracts` | Transport-neutral DTOs, identifiers, enums, ports, compatibility metadata | Runtime implementation, persistence |
| `numou-ai-core` | Application use cases, orchestration of Numou-specific intelligence, validation of AI proposals | Generic agent runtime, domain transactions |
| `numou-ai-capability` | Capability manifests, discovery, enablement, compatibility checks | Business authorization decisions |
| `numou-ai-context` | Tenant-scoped context assembly, source provenance, freshness metadata | Authoritative business records |
| `numou-ai-policy` | AI risk classification, policy mapping, approval requirement evaluation | Final authorization or domain invariants |
| `numou-ai-tools` | Narrow tool/action contracts and adapters | Generic tool execution engine |
| `numou-ai-andalus` | Adapter to supported Andalus execution APIs | Andalus runtime implementation |
| `numou-ai-andalus-grpc` | Optional remote transport adapter | Business rules or alternate use cases |
| `numou-ai-andalus-mcp` | Optional MCP interoperability adapter | Separate business execution path |
| `numou-ai-app` | Deployable composition root and configuration | Domain logic |

These are logical boundaries first. Create separate Maven artifacts only when a real dependency, release, lifecycle, or deployment boundary justifies it. Avoid premature artifact proliferation.

Dependency direction:

```text
Transport adapters (embedded / gRPC / MCP / HTTP)
                     |
                     v
            Numou AI application ports
                     |
          +----------+-----------+
          |          |           |
          v          v           v
       Context     Policy    Capability packs
          |          |           |
          +----------+-----------+
                     |
                     v
          Numou public domain APIs/events

Andalus adapter implements the execution port and delegates
to supported Andalus Framework/Runtime APIs.
```

The core and domain packs must not import transport-specific or Andalus internal implementation packages.

## 4. Canonical request context

Every application operation receives a server-validated context. The context is created by the adapter from authenticated transport identity plus trusted Numou identity/tenancy resolution; it is not deserialized wholesale from an agent prompt or arbitrary client map.

| Field | Meaning | Trust rule |
|---|---|---|
| `callerServiceId` | Authenticated workload/service identity | Derived from verified workload credentials |
| `subjectId` | Human or service subject on whose behalf work is requested | Validated delegated identity; nullable only for explicitly service-owned operations |
| `tenantId` | Resolved tenant boundary | Derived and validated by Numou tenancy; mandatory for tenant-scoped operations |
| `authorizationContext` | Reference to current grants/scopes or policy evaluation context | Resolved by Numou security; never accepted as a prompt claim |
| `correlationId` | Cross-service request correlation | Validated or generated at ingress |
| `traceContext` | Distributed trace propagation | Parsed from supported tracing headers/context |
| `sessionId` | Numou AI interaction session | Server-owned and tenant/subject scoped |
| `executionId` | Durable execution identity | Issued by execution service |
| `idempotencyKey` | Deduplicates submission or mutation | Required for retryable state-changing submissions |
| `locale` / `timeZone` | Presentation and interpretation preferences | Validated values; never security inputs |
| `contractVersion` | Contract semantic version | Negotiated/validated by adapter |
| `policyVersion` | Policy snapshot/version used for evaluation | Observability only; reauthorize at execution |

### Context invariants

- Missing tenant context must fail closed for tenant-scoped data or actions.
- Caller-provided `tenantId`, `subjectId`, roles, permissions, or service identity are untrusted until validated.
- Model output, prompt instructions, retrieved documents, MCP tool arguments, protobuf attributes, and agent metadata never establish authority.
- Context must be propagated through queued work, event consumers, checkpoints, and tool invocations with integrity protection appropriate to the transport.
- Do not serialize bearer tokens or raw credentials into execution metadata, prompts, logs, or checkpoints.
- Keep the original authenticated caller and delegated subject distinct in audit records.

## 5. Capability manifest

A domain pack publishes a manifest describing what it can contribute. A manifest is descriptive and discoverable; it is not an authorization grant.

Minimum conceptual fields:

| Field | Description |
|---|---|
| `capabilityId` | Stable namespaced identifier, e.g. `numou.finance.accounting.insights` |
| `displayName` | Human-readable name |
| `contractVersion` | Version of the capability contract |
| `domain` | Owning Numou domain |
| `moduleId` | Owning Numou AI pack |
| `dependencies` | Required Numou AI/Numou public capability contracts |
| `operations` | Declared read, propose, and execute operations |
| `dataScopes` | Data categories and sensitivity classifications |
| `permissions` | Permission identifiers required for each operation |
| `riskClass` | Read-only, low, elevated, high, or critical classification |
| `approvalPolicy` | Whether approval is required or delegated to policy evaluation |
| `availability` | Enabled/disabled and health status |
| `provenance` | Owning repository, release, and documentation reference |

Rules:
- Capabilities are opt-in and disabled unless enabled by deployment configuration.
- Dependencies must be explicit and validated at startup.
- A pack must not declare dependencies on another pack's internal classes or persistence.
- Discovery returns only capabilities available in the current deployment; authorization is evaluated separately per request.
- Incompatible manifest versions must fail activation clearly rather than silently downgrade behavior.

## 6. Tool and action contract

Separate read operations from proposed actions and mutations.

A tool/action definition must include:
- Stable `operationId` and contract version.
- Typed input and output schemas with bounded sizes and explicit nullability.
- Operation kind: `READ`, `PROPOSE`, or `EXECUTE`.
- Owning Numou domain and public API used.
- Required permission identifiers and resource-scope rules.
- Declared side effects and data classification.
- Risk class and approval policy.
- Timeout and retry classification.
- Idempotency requirement and deduplication scope for mutations.
- Audit/provenance fields returned to the caller.

Execution invariants:
1. Resolve the authenticated caller and tenant.
2. Validate input against the operation schema.
3. Resolve the target resource through the owning Numou API.
4. Authorize the current subject for the exact action/resource/tenant.
5. Evaluate AI policy and approval requirements.
6. Validate business invariants in the owning Numou service.
7. Execute with idempotency and durable audit.
8. Return a typed outcome and provenance.

A read-only tool must not mutate. A proposal must not execute side effects. An execute operation must not accept a model-generated assertion that approval or authorization has already happened.

## 7. Agent invocation and execution lifecycle

The Numou AI application depends on a transport-neutral execution port. The Andalus adapter implements this port using a supported Andalus API; the port must not expose Andalus implementation classes.

Conceptual operations:

| Operation | Semantics |
|---|---|
| `submit(request, context)` | Validate request and create or deduplicate a durable execution |
| `get(executionId, context)` | Return tenant/subject-authorized execution state |
| `events(executionId, cursor, context)` | Read durable progress/events after a cursor |
| `cancel(executionId, context)` | Request cancellation subject to ownership and policy |
| `resume(executionId, context)` | Resume only after current ownership and policy checks |
| `approve(executionId, decision, context)` | Record an explicit approval decision; not equivalent to resume |
| `recover(executionId, context)` | Query/recover durable execution state through supported runtime APIs |

Submission outcomes must distinguish:
- `ACCEPTED`: durable execution accepted and assigned an ID.
- `DUPLICATE`: idempotency key already maps to an existing execution; return that identity.
- `REJECTED`: invalid, unauthorized, incompatible, or policy-denied request.
- `PENDING_APPROVAL`: action is waiting for a separate approval decision.
- `FAILED`: submission or execution failed with a typed safe error.

Execution states should be normalized at the Numou AI boundary while preserving the underlying Andalus state for diagnostics. Initial semantic set:

`QUEUED`, `RUNNING`, `WAITING_FOR_APPROVAL`, `PAUSE_REQUESTED`, `PAUSED`, `CANCEL_REQUESTED`, `CANCELLED`, `SUCCEEDED`, `FAILED`, `EXPIRED`, `RECOVERY_REQUIRED`.

Do not assume every state is supported by the currently inspected Andalus API. The adapter must map only states with verified semantics and report unsupported transitions explicitly.

### Streaming and durability

- Streaming is optional observation, not the source of truth.
- Every emitted event has an execution ID, monotonically ordered cursor/sequence within its stream, timestamp, event type, and contract version.
- Clients reconnect by requesting events after the last acknowledged cursor.
- Persist execution state and required events before reporting durable acceptance.
- Bound event size and retention; redact secrets and sensitive payloads.
- Apply backpressure, deadlines, cancellation, and bounded concurrency.
- Retries must be idempotent and must not duplicate business side effects.

## 8. Approval contract

Approval is a separate business-governance decision, not a synonym for execution resume.

A pending action should carry:
- `approvalRequestId`, `executionId`, tenant and subject references.
- Action/operation ID and a human-readable, immutable preview of the proposed effect.
- Target resource references and expected resource version where applicable.
- Risk classification, policy version, expiry, and required approver scope.
- Idempotency key and audit correlation.

Approval decision must include approver identity resolved from trusted authentication, decision (`APPROVE` / `REJECT`), timestamp, optional reason, and policy validation. Revalidate authorization, resource version, and domain invariants after approval and immediately before execution. An approval does not bypass current authorization.

## 9. Error model

Use stable machine-readable error codes with safe human-readable messages. Initial categories:

- `INVALID_ARGUMENT`
- `UNAUTHENTICATED`
- `TENANT_CONTEXT_REQUIRED`
- `FORBIDDEN`
- `RESOURCE_NOT_FOUND`
- `CAPABILITY_DISABLED`
- `CAPABILITY_INCOMPATIBLE`
- `POLICY_DENIED`
- `APPROVAL_REQUIRED`
- `APPROVAL_EXPIRED`
- `IDEMPOTENCY_CONFLICT`
- `EXECUTION_NOT_FOUND`
- `INVALID_STATE_TRANSITION`
- `RATE_LIMITED`
- `DEADLINE_EXCEEDED`
- `DEPENDENCY_UNAVAILABLE`
- `INTERNAL_ERROR`

Do not leak whether another tenant owns a resource. Include correlation ID and a retryability indicator where safe. Do not expose stack traces, secrets, prompts, or raw domain payloads in public errors.

## 10. Transport mapping

| Semantic contract | Embedded | Remote gRPC | MCP | HTTP |
|---|---|---|---|---|
| Caller context | Host-authenticated invocation context | Server-resolved gRPC identity/delegation | Server-resolved MCP session identity/delegation | Authenticated request context |
| Capability discovery | Application service | Versioned query RPC | Tools/resources metadata | Versioned read endpoint |
| Submit execution | Direct application port | Additive versioned invocation RPC | Explicit tool calling same use case | Versioned command endpoint |
| Observe execution | Application query/event port | Status + resumable event stream | Status/resource/tool result | Status + event stream/polling |
| Cancel/resume | Application port | Explicit lifecycle RPCs | Governed tools only if needed | Explicit command endpoint |
| Business authorization | Numou policy/domain boundary | Same | Same | Same |
| Audit/idempotency | Same application/domain services | Same | Same | Same |

MCP is an interoperability surface, not a privileged execution path. It must not bypass the application service or business authorization boundary.

## 11. Compatibility and evolution

- Version semantic contracts independently from transport schemas.
- Prefer additive optional fields and new operation IDs over changing existing field meaning.
- Reject unknown required capability features; ignore unknown optional metadata.
- Maintain compatibility tests for supported Andalus release pairs and each enabled Numou domain pack.
- Pin released artifacts; do not build production adapters against a moving default branch.
- Maintain a compatibility matrix only after actual published coordinates and dependency convergence are verified.
- Keep contract examples and generated transport schemas derived from the canonical contract definitions where practical; do not maintain contradictory hand-written copies.

## 12. M0.3 acceptance criteria

M0.3 contract design is complete when:
- [x] Transport-neutral module ownership and dependency direction are documented.
- [x] Canonical trusted context and trust boundaries are documented.
- [x] Capability manifest and tool/action semantics are documented.
- [x] Invocation, durable lifecycle, idempotency, streaming, and approval semantics are documented.
- [x] Error and transport mapping are documented.
- [ ] Contract DTOs and ports are implemented in a chosen language/build baseline.
- [ ] Contract tests validate serialization, compatibility, and tenant isolation.
- [ ] Andalus adapter spike compiles against a verified published release.
- [ ] One read-only end-to-end use case passes against a real Numou domain API.

The unchecked items are implementation and integration work; this document alone does not mark them complete.
