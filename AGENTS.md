- `CapabilityInvocationService` has a preferred constructor using `LeasedInvocationIdempotencyPort`; new integrations must use it with a durable fenced adapter. The legacy `InvocationIdempotencyPort` constructor is migration-only and must not be selected for new deployments. Fake in-memory lease tests do not establish production safety. Do not remove compatibility until callers are migrated; do not enable production writes until durable lease/fencing, domain transaction idempotency/outbox, recovery, and pre-dispatch audit are verified.
# AGENTS.md

Repository-wide instructions for human and AI contributors.

## Product boundary

- This repository is **Numou AI**, the domain-intelligence and ecosystem-integration layer for Numou.
- Andalus is the agentic framework/runtime. Before implementing an agent, tool executor, planner, provider router, generic memory engine, RAG engine, workflow engine, guardrail engine, human-task engine, or observability subsystem, inspect the corresponding Andalus capability and reuse its supported contract.
- Numou capability repositories remain authoritative for business entities, invariants, transactions, authorization decisions, and domain workflows.
- Do not duplicate Numou domain logic in prompts, agents, local databases, or AI-specific services.
- Do not add changes to Andalus or Numou repositories implicitly. Record required upstream contract changes separately and coordinate them explicitly.

## Mandatory discovery before implementation

1. Read the Numou AI README and architecture documents, including `docs/architecture/INTEGRATION-CONTRACTS.md`, `docs/architecture/CORE-CONTRACT-DESIGN.md`, and `docs/architecture/TECHNOLOGY-DEPENDENCY-AUDIT.md` before changing contracts or creating modules.
2. Inspect the current Andalus Framework and Runtime APIs, module membership, dependency coordinates, compatibility/version policy, and relevant tests. Do not rely on README claims alone. Before adding Maven dependencies, verify published artifact coordinates and resolve them in a clean repository; a POM declaration or local checkout is not proof of publication.
3. Inspect the target Numou capability repository's public APIs, events, authorization model, tenant model, and persistence ownership.
4. Check whether an equivalent capability already exists before creating a module or abstraction.
5. Record ownership, dependency direction, contract version, and test strategy for cross-repository changes.

## Architecture rules

- Keep Numou AI domain adapters separate from Andalus generic runtime implementations.
- Depend on published public contracts/artifacts, not sibling-repository source paths, internal packages, or private persistence models.
- Keep module dependencies acyclic and optional. A deployment that enables only Finance AI must not require Commerce, CRM, Workforce, or Logistics.
- Keep domain-specific agents, skills, prompts, tools, knowledge projections, and policies in their owning Numou AI capability module.
- Keep generic model/provider routing, agent execution, orchestration primitives, durable runtime, generic memory/retrieval engines, MCP infrastructure, sandbox execution, HITL infrastructure, and runtime observability in Andalus when supported there.
- If an Andalus contract is missing, propose the smallest additive upstream contract change rather than creating a competing Numou AI runtime abstraction.
- Use stable Numou IDs and versioned API/event contracts. Do not import another repository's domain entities or database mappings.
- Treat AI output as untrusted input. Validate structured output and enforce domain invariants in the owning Numou service.
- Tool permissions are not inferred from agent identity, prompt instructions, model choice, or memory. Authorize each operation at the Numou boundary using the authenticated subject, tenant, resource, action, and current policy.
- Propagate tenant, subject, correlation, trace, and idempotency context through synchronous and asynchronous execution. Never fall back to a global/default tenant in production.
- Separate conversation/session state, agent working memory, business knowledge projections, and authoritative Numou records. Define retention, provenance, deletion, and access controls for each.
- Require policy-controlled human approval for configured high-impact or irreversible operations. Preview/validate before execution where possible.
- Never place credentials or provider secrets in prompts, source files, agent definitions, or logs. Store secret references in configuration and resolve them through the host's secret facility.
- Avoid logging prompts, private business data, personal data, credentials, tokens, or full tool payloads by default.

## Capability manifest and registry rules

- Capability IDs and operation IDs are stable public identifiers; do not derive them from Java class names or display labels.
- Capability versions use strict `MAJOR.MINOR.PATCH` values. Dependency constraints are exact versions or the explicit wildcard until a deliberate range contract is introduced.
- A manifest is declarative metadata, never a permission grant.
- Required dependencies must be present and version-compatible. Optional dependencies may be absent. Reject duplicate IDs and dependency cycles.
- Registration and enablement are separate decisions. Artifact presence or successful registration must not implicitly enable a capability.
- A capability with a disabled or unavailable required dependency is not discoverable as enabled or resolvable for operation dispatch.
- Discovery and operation resolution do not authorize a caller. Enforce current tenant, subject, resource, action, and policy at the owning Numou service on every invocation.
- READ, PROPOSE, and EXECUTE have distinct semantics. PROPOSE must not mutate business state. EXECUTE delegates final validation and transaction ownership to the domain service.
- HIGH/CRITICAL EXECUTE operations must declare an approval-policy reference. The reference is metadata; approval must still be recorded by the authorized approval owner.
- Keep registry ports transport-neutral. In-memory implementations are suitable for tests/composition only; do not treat them as distributed or durable registries.

## Capability invocation rules

- Route capability execution through the core invocation service; do not dispatch directly from an agent, prompt, model output, or transport handler.
- Resolve only enabled capabilities and operations. Return safe unavailable/not-found errors without leaking registry internals.
- Build `RequestContext` at a trusted ingress from authenticated identity and authoritative tenant resolution. Never deserialize it from model output or accept caller-supplied permission claims as proof.
- Call the authorization port for every invocation. Authorization adapters must use current Numou Security/domain policy and fail closed on errors, missing tenant context, stale identity, or indeterminate decisions.
- Perform authorization before any domain operation handler is called.
- For HIGH/CRITICAL EXECUTE operations, require an authoritative APPROVED decision from the approval owner. PENDING, REJECTED, missing, or unavailable approval must block dispatch.
- Approval checks must be bound to trusted tenant, service principal, delegated subject, capability ID/version, operation, approval policy, and the exact request fingerprint produced for idempotency. Expired, mismatched, or differently consumed approvals fail closed. A retry may be treated as approved only when the owner proves it is the same tenant/idempotency key/fingerprint; approval lookup is not atomic consumption.
- Dispatch READ, PROPOSE, and EXECUTE through distinct methods. PROPOSE must not commit state; EXECUTE must call the owning domain public API, which revalidates invariants and owns its transaction.
- The invocation service is orchestration, not a substitute for tenant enforcement, authorization, approval records, input schema validation, idempotency enforcement, or domain invariants.
- Inject a mandatory trusted input-schema validator into the invocation service. Validate only after authorization and before approval/dispatch. Never provide a permissive default; schema lookup/validation errors fail closed. Resolve schema IDs and versions only through a trusted registry, never from model/request-provided schema definitions.
- Require tenant-scoped idempotency for PROPOSE/EXECUTE operations. The atomic store must compare a deterministic request fingerprint, replay completed results, and reject in-progress/conflicting claims. READ operations may bypass idempotency. Never claim exactly-once execution; document and reconcile unresolved claims and coordinate with domain-side idempotency/outbox.
- Scope idempotency identities by tenant, capability, operation, and opaque caller key. Bind request fingerprints to deterministic canonical envelopes that include the payload and relevant contract/schema versions; never assume raw JSON bytes are canonical. The core contract must not claim durable or exactly-once behavior before an atomic store and domain-side transaction coordination exist.
- Inject a mandatory structured invocation audit port. Audit authorization, schema, approval, idempotency, and dispatch outcomes with tenant/subject/correlation/capability/operation/fingerprint metadata, but never raw prompts, payloads, tokens, approval IDs, or idempotency keys. Audit append must be durable/idempotent; fail closed before dispatch when required audit persistence is unavailable. Never retry a domain operation solely because a terminal audit append failed; reconcile audit and idempotency records independently.

## Integration contracts

- Prefer versioned REST/gRPC APIs, asynchronous events, and explicit tool schemas.
- Define read tools and write tools separately; write tools must declare side effects, idempotency behavior, required permissions, and approval requirements.
- Tool schemas must be narrow, typed, validated, and scoped to a tenant and authorized resource set.
- Use outbox/inbox, idempotency keys, and replay-safe consumers for event-driven actions where appropriate.
- Keep AI-specific projections rebuildable from authorized source data; do not treat vector or graph indexes as the system of record.
- Record source references and freshness for retrieved facts. Distinguish observed facts, inferred conclusions, recommendations, and proposed actions.

## Java and build

- Keep `contracts` and `core` on Java 21 and free of Andalus, Quarkus, gRPC, and MCP implementation dependencies. Optional adapters may raise their own Java baseline only when their upstream dependencies require it.
- Follow the Java, Quarkus, Maven, and Andalus compatibility baseline selected for this repository; document it before introducing modules.
- Use Maven Wrapper if the repository adopts Maven.
- Centralize dependency versions in the parent/BOM. Avoid dynamic versions and undeclared snapshots in release builds.
- Keep public API modules free of infrastructure-specific implementation dependencies.
- Do not create a monorepo dependency on local sibling checkouts. CI must be able to resolve published dependencies and build this repository independently.

## Tests and quality gates

- Add unit tests for domain adapters, policy mapping, tool schemas, and validation.
- Add contract tests against the public Andalus and Numou interfaces used by each adapter.
- Test tenant isolation, authorization denial, stale permissions, duplicate delivery, retries, timeouts, cancellation, malformed model output, tool failure, approval rejection, and partial failure.
- Test that unauthorized or unapproved writes cannot execute even when an agent requests them.
- Test module optionality: each capability module must build and run without unrelated Numou AI modules.
- Do not skip, weaken, or delete tests to obtain a green build.
- Report commands actually run and distinguish verified results from assumptions.

## Documentation and delivery

- Update module documentation, examples, configuration references, and migration notes when contracts change.
- Maintain a capability ownership matrix and an Andalus compatibility matrix.
- Prefer one coherent PR per milestone, with focused commits, rather than many tiny PRs.
- Final summaries must list changed files/modules, verification performed, known gaps, upstream changes required, and compatibility implications.

- Invocation adapters must propagate trusted absolute deadlines and cooperative cancellation controls; never trust model-supplied deadlines as authority. Check before dispatch, pass controls to domain adapters, and never assume cancellation or timeout rolls back a committed transaction. Map domain failures to stable safe codes and explicit retryability; never automatically retry mutations without domain idempotency/reconciliation.
- Invocation recovery must use expiring leases with monotonically increasing fencing tokens and authoritative domain transaction/outbox evidence. Lease expiry, timeout, cancellation, or worker loss never proves non-commit. Unknown outcomes remain unresolved; retry is permitted only after a definitive not-committed result and an atomic fencing transition that invalidates stale workers. Do not claim exactly-once execution.

- `CapabilityInvocationService` has an opt-in constructor wired to `LeasedCapabilityDispatcher`; the legacy constructor remains for source migration. Do not claim production lease/fencing protection until a durable adapter, dispatcher lifecycle audit hook, domain-side idempotency/outbox integration, and real-store recovery/concurrency tests exist. Persist `DISPATCH_STARTED` before domain dispatch; preserve `CLAIMED_NOT_DISPATCHED` when termination is observed before that marker; unresolved post-marker outcomes remain `OUTCOME_UNKNOWN` until authoritative domain evidence is available.
- The lease-aware idempotency port must enforce atomic ownership transitions using tenant-scoped identity, fingerprint, claim ID, and monotonically increasing fencing token. Persist dispatch-start before domain dispatch; treat post-dispatch uncertainty as unresolved until authoritative domain idempotency/outbox evidence exists. Never redispatch on lease expiry alone. The legacy idempotency port remains active until the lease-aware adapter and dispatcher integration are tested together.
- Mutating domain adapters must propagate the invocation's trusted InvocationIdentity and RequestFingerprint to the owning Numou service and enforce them atomically with the domain transaction/outbox. READ invocations carry neither. This handoff does not replace domain authorization, validation, or invariant checks and does not imply exactly-once execution.


- PostgreSQL is the selected first durable lease-store reference target, but keep it in an optional adapter module; do not add PostgreSQL/JDBC dependencies to `contracts` or `core`. Follow `docs/architecture/POSTGRES-INVOCATION-STORE.md`: uniqueness is tenant + idempotency key, with capability/operation/fingerprint as immutable binding metadata. Use database time and atomic fencing; never use JVM-local locks/counters as a distributed ownership primitive.
- The leased dispatcher must audit the actual store acquisition decision through its pre-dispatch callback before any dispatch marker or domain call. Audit failure after ACQUIRED leaves the claim pre-dispatch and blocks the domain call; terminal audit failure after commit must never trigger redispatch.


- The optional `adapters/postgres` module implements the lease port with JDBC and the V1 SQL migration. Keep PostgreSQL code out of `contracts` and `core`. The host owns migration execution and DataSource lifecycle. Do not enable production writes until real PostgreSQL integration/concurrency/fencing tests, recovery reconciliation, durable audit, and domain-side idempotency/outbox are complete.

- The optional PostgreSQL adapter includes `PostgresInvocationRecoveryStore`. Recovery outcomes must come from authoritative domain transaction/outbox evidence. `NOT_COMMITTED` advances the local fencing generation, but this database fence alone does not prevent a stale remote domain call from committing; domain adapters must enforce the same idempotency identity and fencing/replay contract before mutation retries are enabled.

- Domain adapters receive trusted `InvocationIdentity`, `RequestFingerprint`, and the durable lease `fencingToken` on leased mutations. Forward all three to the owning Numou service. The domain service must atomically bind tenant/key/capability/operation/fingerprint, reject stale fencing generations, and coordinate the business mutation, replay result, and outbox record in one transaction. A positive fencing token is not authorization. Never treat lease expiry as proof of non-commit; `NOT_COMMITTED` requires proof that no older in-flight domain transaction can still commit. A zero fencing token indicates the legacy path and is not production-safe for mutations.

- The optional `adapters/finance-accounting` module is a boundary adapter only. Its `FinanceAccountingGateway` must be implemented by a Finance-owned integration layer using public application APIs. Never claim Finance mutation safety until that implementation atomically enforces tenant scope, current authorization, idempotency fingerprint, fencing generation, domain result replay, and outbox in the Finance transaction. The adapter intentionally rejects mutations without a positive lease fencing token.
