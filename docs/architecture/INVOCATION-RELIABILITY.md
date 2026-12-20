# M0.8 — Invocation Reliability and Contract Validation

## Status

Design/acceptance specification. This document does not claim that the controls below are implemented. M0.7 provides the initial authorization/approval/dispatch boundary; M0.8 closes the reliability and contract-validation gaps before domain packs are connected.

## Audit findings from M0.7

The current invocation service correctly resolves enabled operations, validates the minimum trusted context fields, calls authorization before dispatch, fails closed when authorization or approval providers fail, and separates READ, PROPOSE, and EXECUTE handlers.

The following production concerns remain:

1. `RequestContext.idempotencyKey` exists but the invocation path does not enforce or consume it. A retried payment/posting operation could therefore reach the domain adapter more than once unless every adapter independently protects itself.
2. Operation descriptors declare input/output schema identifiers and versions, but the invocation service does not validate the supplied JSON against the declared input contract.
3. There is no invocation audit port recording the decision and outcome. Logs alone are not a durable audit trail.
4. The invocation contract does not yet define bounded execution deadlines, cancellation propagation, or a stable mapping for domain adapter failures.
5. Approval lookup is passed the request context and descriptor, but the contract needs an explicit binding to a stable invocation/request identity so an approval cannot be reused for a different payload or operation instance.

These are gaps to close; do not solve them by adding a second business authorization engine or moving domain invariants into Numou AI.

## M0.8 goals

### 1. Schema validation

- Add a transport-neutral input validation port.
- Validate the input against the operation descriptor's schema ID and schema version.
- Perform validation after authorization to avoid exposing schema details to unauthorized callers.
- Reject missing, malformed, oversized, and schema-incompatible inputs before dispatch.
- Treat schema references as identifiers resolved by a trusted schema registry; never accept executable schema definitions from model output.
- Keep output validation as a separate optional policy, because some domain APIs may return streaming or opaque payloads.

### 2. Idempotent invocation

- Define an invocation identity scoped by tenant, capability, operation, and caller-provided idempotency key.
- Require an idempotency key for mutating PROPOSE/EXECUTE operations; READ may omit it.
- Bind the idempotency record to a canonical request fingerprint, including the validated payload and operation contract version.
- Define atomic outcomes: NEW/CLAIMED, COMPLETED (replay stored result), IN_PROGRESS, and CONFLICT (same key, different fingerprint).
- Never execute a mutating operation when the idempotency store is unavailable or the key is already in progress.
- Persist completion/result only after the domain adapter returns successfully. Define recovery for a process crash between domain commit and idempotency completion; prefer domain-side idempotency/outbox coordination rather than claiming exactly-once delivery.
- Keep domain services responsible for transaction-level idempotency. The AI invocation layer provides a replay guard, not a replacement for domain guarantees.

### 3. Approval binding

- Bind approval to tenant, subject/delegation, capability ID/version, operation ID, request fingerprint, and expiry.
- Require the approval owner to verify this binding and return an authoritative decision.
- Do not accept an approval boolean, approval ID, or approval text supplied by the model as proof.
- Define whether approval is single-use and how it is atomically consumed with the domain operation. This must be coordinated with the approval owner and domain transaction boundary.

### 4. Audit events

- Add an audit port with structured, privacy-minimized events for request accepted, authorization denied/unavailable, approval denied/pending/unavailable, validation rejected, dispatch started, dispatch completed, and dispatch failed.
- Include tenant, subject/service principal, correlation ID, invocation ID, capability/operation version, decision code, timestamps, and request fingerprint where policy permits.
- Never record raw prompts, tokens, secrets, or full business payloads by default.
- Audit delivery must not silently turn a successful domain commit into a reported failure that invites unsafe retries. Define durable outbox ownership and failure policy with the host/domain platform.

### 5. Execution limits and errors

- Define deadline/timeout and cancellation propagation in the invocation contract.
- Map adapter failures to stable safe error categories; preserve causes internally without leaking stack traces or sensitive data to callers.
- Distinguish retryable infrastructure failure from permanent validation, authorization, approval, and domain rejection.
- Never automatically retry EXECUTE unless the idempotency contract and domain adapter explicitly support it.

## Non-goals

- No business authorization engine inside Numou AI.
- No AI-owned payment, accounting, identity, or other domain transaction.
- No claim of exactly-once execution across independent services.
- No durable registry implementation in this milestone.
- No transport-specific HTTP/gRPC/MCP dependencies in contracts or core.
- No mandatory database, message broker, schema library, or observability vendor in the core modules.

## Suggested implementation sequence

1. Add versioned invocation identity and request fingerprint contracts.
2. Add input schema validation port and fail-closed invocation integration.
3. Add idempotency port with atomic claim/replay/conflict semantics and tests.
4. Bind high-risk approval to invocation identity and payload fingerprint.
5. Add structured audit port and outcome events.
6. Add deadline/cancellation and stable error mapping.
7. Add contract tests for concurrent duplicate delivery, crash/recovery behavior, tenant scoping, payload mismatch, approval replay, schema mismatch, and audit failure policy.

## Acceptance criteria

- An unauthorized caller cannot use validation responses to enumerate protected schemas.
- A mutating operation without an idempotency key is rejected before dispatch.
- Concurrent requests with the same tenant/key/fingerprint produce at most one dispatch; a completed retry receives the stored result.
- Reusing a key with a different payload or operation is rejected as a conflict.
- An unavailable idempotency store blocks mutating dispatch.
- A high-risk approval cannot be replayed for another tenant, subject, operation version, or payload.
- Domain adapter errors are mapped without exposing internal details.
- Tests prove no duplicate dispatch under concurrent requests and explicitly document the unavoidable crash window unless domain transaction coordination closes it.
- Core and contracts remain Java 21 and free of Andalus, Quarkus, gRPC, MCP, and vendor-specific infrastructure dependencies.


## M0.8.1 implementation update

The contracts module now contains:

- `InvocationIdentity`: immutable tenant/capability/operation/idempotency-key scope, with a factory from trusted `RequestContext` that rejects a missing key.
- `RequestFingerprint`: validated SHA-256 digest value object and helper that hashes a bounded canonical-envelope byte sequence.

The fingerprint helper deliberately does not canonicalize JSON. A later trusted schema/canonicalization adapter must produce deterministic bytes and include payload plus capability/operation/schema contract versions in the envelope. Hashing arbitrary raw JSON is not sufficient because equivalent JSON can have different byte representations.

This increment defines contracts only. It does not yet enforce idempotency, reserve keys atomically, persist results, or change invocation dispatch. Those behaviors belong to M0.8.3 after schema validation and canonical envelope production are defined.


## M0.8.2 implementation update

The core now requires an `InputSchemaValidationPort` as part of `CapabilityInvocationService` construction. Invocation order is:

1. Resolve enabled capability and operation.
2. Ask the authorization owner for a current decision.
3. Validate input against the operation descriptor's trusted schema ID and version.
4. Enforce approval where required.
5. Dispatch to the owning domain adapter.

Validation failures and schema-registry/provider failures have distinct safe error categories. A null or indeterminate validation result fails closed. Tests cover invalid input, validator unavailability, and the guarantee that unauthorized callers never reach the schema validator.

This is intentionally a provider port, not a bundled JSON Schema engine. A concrete schema registry/validator adapter must be selected and security-reviewed separately, including parser depth/token limits, reference resolution allowlists, schema immutability/versioning, and payload-size limits. No user/model-supplied schema definitions are accepted. The core does not yet prove that arbitrary input strings are syntactically valid JSON; that is the responsibility of the concrete validator adapter.

The validator is injected as a required dependency: there is no permissive default implementation. This is a deliberate fail-closed API change for composition roots.


## M0.8.3 implementation update

Core now requires two additional ports for mutating operations:

- `InvocationFingerprintPort` produces a `RequestFingerprint` from the trusted capability manifest, operation descriptor, and validated input. The production implementation must construct deterministic canonical envelope bytes and include capability version, operation identity/version, schema identity/version, and canonical payload. It must not hash arbitrary raw JSON bytes.
- `InvocationIdempotencyPort` exposes atomic `claim` and `complete` operations. Claim outcomes are `CLAIMED`, `COMPLETED` (with stored result), `IN_PROGRESS`, and `CONFLICT`. The backing adapter must implement these atomically across all application instances.

Invocation behavior is now:

1. Authenticate/validate trusted context, resolve enabled capability and operation.
2. Authorize, validate input schema, and enforce any required approval.
3. For `PROPOSE` and `EXECUTE`, require an idempotency key and derive the tenant/capability/operation identity.
4. Compute the request fingerprint and atomically claim the identity.
5. Replay a completed result; reject in-progress and conflicting requests; dispatch only for a new claim.
6. Persist the successful result against the same identity/fingerprint before returning it.

`READ` operations do not require or consume an idempotency key. Store/fingerprint failures fail closed for mutating operations. The test suite includes replay, payload conflict, in-progress duplicate, missing key, unavailable store, and concurrent duplicate suppression.

Important limitations: this increment defines the atomic storage contract and invocation enforcement, not a production database implementation. The in-memory test store is test-only. The store adapter must provide a unique constraint/transaction or equivalent cross-node atomic primitive and durable result storage. If the domain call fails or the process crashes after the claim, the claim remains unresolved; if the domain commits but completion persistence fails, callers receive an unavailable error while the claim remains unresolved. A reconciliation/lease protocol and domain-side idempotency/outbox coordination are required before production deployment. This is not exactly-once execution, and the AI layer cannot close the domain-commit/replay-record crash window by itself.


## M0.8.4 implementation update

The approval port now receives the trusted `RequestContext`, the resolved `CapabilityManifest` (including capability version), the resolved `OperationDescriptor`, and the computed `RequestFingerprint`. The fingerprint is computed after authorization and schema validation, before approval lookup, and the same fingerprint is then used for the idempotency claim. This prevents approval and replay logic from independently deriving different request identities.

The approval owner must verify:
- tenant;
- service principal and delegated subject from trusted context;
- capability ID and version;
- operation identity and declared approval policy;
- request fingerprint, including canonical payload and schema contract versions;
- approval expiry, status, and lifecycle.

The port adds explicit outcomes for expired approvals, binding mismatches, and approvals consumed by another invocation. These outcomes fail closed and block dispatch. The approval reference remains manifest/descriptor policy metadata; it is not itself proof of approval.

Retry semantics are important: an approval owner may return `APPROVED` for an already-consumed approval only when it proves the same tenant, idempotency key, and request fingerprint. That permits a completed idempotent retry to reach the replay check without authorizing a second domain dispatch. An approval consumed for any different invocation must be rejected. The approval lookup itself is not an atomic consume operation; single-use consumption must be coordinated by the approval owner with the domain transaction/workflow/outbox.

Tests verify that the approval adapter receives the exact capability version and fingerprint later used by idempotency, and that a binding mismatch blocks dispatch. No approval database, workflow engine, or production approval adapter is introduced in this milestone.


## M0.8.5 implementation update

Core now requires an `InvocationAuditPort` and emits structured `InvocationAuditEvent` records for authorization, input validation, approval, idempotency, and domain dispatch. Events carry tenant, service principal, delegated subject, correlation ID, capability ID/version, operation ID/kind, stage, outcome, optional request fingerprint, and a stable failure code.

The event deliberately excludes prompts, raw input/output JSON, credentials, bearer tokens, approval identifiers, and idempotency keys. The fingerprint is a digest, not a substitute for payload retention or a business record. Event IDs are generated uniquely; adapters must make append idempotent by event ID. The contract is transport- and vendor-neutral.

Audit persistence is required before progressing through a decision or dispatch boundary. If the audit provider is unavailable before domain dispatch, invocation fails closed. The audit adapter must be durable and should use an outbox/transactional append so an acknowledged event is not lost. For mutating operations, a failure after the idempotency claim can leave an unresolved claim; this is intentionally not released automatically because dispatch state may be uncertain. The idempotency recovery/reconciliation process must resolve it. If the domain operation and idempotency completion succeed but the final audit append fails, the caller receives an audit-unavailable error; a retry can replay the stored result without redispatching, while the audit adapter/operator must reconcile the missing terminal event.

This core contract does not provide a database, event broker, retention policy, tamper-evident storage, SIEM integration, or cross-system transaction. Production adapters must define append durability, access controls, retention/deletion obligations, encryption, event ordering, duplicate handling, delivery monitoring, and outbox reconciliation. Audit failure must never trigger a second domain execution.


## M0.8.6 implementation update

Core now supports a trusted per-invocation `InvocationControl` containing an absolute deadline and cooperative `CancellationSignal`. The existing two-argument `invoke(command, context)` entry point remains compatible and applies a 30-second default deadline. Supplied deadlines are capped at five minutes by the core control value, and adapters can read the remaining budget for downstream timeout propagation. Trusted transport/runtime adapters may call the overload that supplies an ingress-established deadline and live cancellation signal; deadlines must not be accepted from model-generated tool arguments.

The service checks control before starting, after policy/approval work, before claiming idempotency, and immediately before dispatch. The control is also propagated in `CapabilityOperationPort.OperationInvocation`, so domain adapters can enforce it during long-running work. Cancellation is cooperative: adapters must poll/check the signal or bind it to their own cancellation mechanism. The core does not create threads, interrupt arbitrary code, or forcibly terminate a running transaction.

A deadline or cancellation observed before dispatch prevents the domain call. Once dispatch has begun, an adapter must report its actual outcome. A caller timeout or cancellation is not evidence that a domain transaction rolled back; mutating operations retain their idempotency claim for replay/reconciliation when the result is uncertain. The core deliberately does not perform an automatic retry.

Domain adapters can throw typed `DomainOperationException` outcomes. Core maps these to stable safe codes: permanent validation/rejection, conflict, temporary unavailability, timeout, cancellation, and unknown failure. `CapabilityInvocationException.retryable()` is explicit; it is true only when the adapter classifies an infrastructure/unknown failure as safe to retry. Public messages do not include adapter exception messages or stack details. Transport adapters should map these codes to their own HTTP/gRPC/MCP error envelopes without changing their meaning.

Tests cover expired deadlines, cooperative cancellation, permanent rejection, retryable infrastructure failure, safe messages, and prevention of dispatch when control is already terminated.

Limitations: this is cooperative control, not a hard execution sandbox. A blocking adapter that ignores the supplied control cannot be safely stopped by core. Production adapters must propagate remaining deadline budgets to downstream calls, honor cancellation, use domain-side idempotency, and distinguish "not started", "cancelled before commit", "committed", and "outcome unknown". A cancellation request after commit cannot reverse the business operation.


## M0.8.7 recovery and reconciliation contract

The core now defines an explicit recovery boundary for abandoned mutating invocations. A recovery candidate carries the tenant-scoped invocation identity, request fingerprint, opaque claim ID, monotonically increasing fencing token, lease expiry, and dispatch state (CLAIMED_NOT_DISPATCHED, DISPATCH_STARTED, or OUTCOME_UNKNOWN).

Recovery follows these rules:

1. A worker may inspect only claims whose lease has expired according to the storage adapter's authoritative clock/transaction.
2. Expiry is a liveness signal, not proof that the domain operation did not commit. Never redispatch solely because a lease expired, a caller timed out, or a worker disappeared.
3. Resolve the outcome through the owning Numou domain service or its durable transaction/outbox record, using the stable tenant/idempotency identity. Do not infer it from AI logs or exception text.
4. If the authoritative domain record proves commit, reconcile the stored result as COMPLETED so future retries replay it.
5. Permit retry only when the authoritative domain record proves no commit and the recovery store atomically advances the fencing token / invalidates the previous worker before allowing a new claim owner.
6. If the outcome cannot be proven, keep the invocation unresolved and require later reconciliation or operator review. Do not guess.
7. Every completion/reconciliation transition must compare the current claim ID and fencing token. A stale worker must not complete, renew, or dispatch after losing ownership.

InvocationRecoveryPort defines the candidate, authoritative outcome, and recovery decision contract. Its implementation must make findExpiredClaims and reconcile safe across nodes and concurrent recovery workers. RETRY_PERMITTED is valid only after a definitive NOT_COMMITTED outcome and an atomic fencing transition. UNKNOWN must never produce RETRY_PERMITTED.

This increment is a contract boundary, not a production recovery worker or database adapter. The current invocation dispatcher/idempotency port is not yet wired to claim leases or fencing, so this interface alone does not make the existing dispatch path crash-safe. Production rollout remains blocked until the durable idempotency adapter, dispatch-start marker, domain-side idempotency/outbox lookup, fencing checks, and recovery worker are implemented and contract-tested together. Cross-service exactly-once execution is still not claimed.


## M0.8.8 lease-aware idempotency lifecycle

A separate `LeasedInvocationIdempotencyPort` now defines the ownership-aware lifecycle without silently changing the existing `InvocationIdempotencyPort` contract. It is intended for the next dispatcher integration increment.

The lifecycle is:

1. `acquire(identity, fingerprint, leaseDuration, now)` atomically returns ACQUIRED with an ownership lease, COMPLETED with the stored result, IN_PROGRESS, CONFLICT, or RECOVERY_REQUIRED.
2. `renew(lease, leaseDuration, now)` extends only the current owner lease and returns the refreshed ownership proof.
3. `markDispatchStarted(lease, now)` durably marks the transition before the adapter is called.
4. `markOutcomeUnknown(lease, now)` preserves uncertainty when the adapter may have committed but the caller cannot establish the result.
5. `complete(lease, result, now)` persists replay data only when the complete ownership tuple remains current.

The lease binds tenant-scoped identity, request fingerprint, opaque claim ID, monotonically increasing fencing token, expiry, and dispatch state. Every mutating transition must compare all ownership fields atomically. Stale lease holders must be rejected, even if their original worker resumes after a pause or network partition.

Adapter requirements:

- Use a database uniqueness constraint for tenant + idempotency key, with capability, operation, and fingerprint bound as immutable metadata.
- Generate a new fencing token only in the same atomic transaction that transfers ownership.
- Use the database/coordination store clock for lease expiry decisions; do not trust caller clocks for ownership.
- Bound lease durations and renewal frequency. Do not permit unbounded leases.
- Persist DISPATCH_STARTED before calling the domain adapter. A crash after this point is potentially ambiguous.
- Keep OUTCOME_UNKNOWN unresolved until the owning domain's idempotency record or transactional outbox proves commit or non-commit.
- A RETRY_PERMITTED decision must invalidate the previous fence before a new owner can dispatch.
- Require the domain adapter to enforce the same stable idempotency identity in its own transaction boundary. Fencing the AI worker alone cannot stop an already-issued remote request from committing.

This increment adds only the Java contract and value-invariant tests. It does not implement a database adapter, in-memory production store, worker, or dispatcher integration. The current `CapabilityInvocationService` still uses the legacy claim/complete port; do not wire the new port into production until an adapter and domain-side idempotency protocol exist. The next increment must integrate it with dispatch and prove stale-worker rejection, crash recovery, and no unsafe redispatch in multi-threaded tests.

## M0.8.9 domain-side idempotency handoff

Mutating OperationInvocation values now carry the exact trusted InvocationIdentity and computed RequestFingerprint used by the AI invocation boundary. READ invocations carry neither. The pair is validated as all-or-nothing, and the identity must match the resolved capability and operation.

Domain adapters must pass this identity and fingerprint to the owning Numou service as idempotency metadata. The domain service must atomically bind the tenant-scoped identity and fingerprint to its own transaction/outbox and replay the authoritative result on duplicate delivery. It must reject a reused identity with a different fingerprint. The AI-side fingerprint is a stable request binding, not a substitute for domain validation or authorization.

This is an additive handoff contract only. It does not implement a domain database adapter, prove cross-service exactly-once execution, or activate the lease-aware idempotency port. The lease-aware dispatcher remains gated on a durable store, domain-side idempotency/outbox evidence, fenced ownership transitions, and recovery contract tests. Existing four- and five-argument OperationInvocation constructors remain available for source compatibility; production mutation dispatch through CapabilityInvocationService supplies the identity/fingerprint pair.


## M0.8.10 lease-aware dispatch coordinator

`LeasedCapabilityDispatcher` is an additive core coordinator for a mutating invocation that has already passed authorization, schema validation, and approval. It acquires a lease, handles replay/conflict/in-progress/recovery-required decisions, persists `DISPATCH_STARTED` before invoking PROPOSE/EXECUTE, and completes through the same lease ownership proof. If dispatch or completion becomes uncertain, it attempts to mark the claim `OUTCOME_UNKNOWN` and never releases it for blind retry. A caller already cancelled/expired before the dispatch marker leaves the claim in `CLAIMED_NOT_DISPATCHED`.

The coordinator was initially additive; M0.8.11 subsequently added an opt-in `CapabilityInvocationService` constructor that routes PROPOSE/EXECUTE through it. The legacy constructor remains for source migration. This is still not a production-ready path: no durable database adapter, recovery worker, or production audit lifecycle integration is included. The coordinator uses an injected clock for testability, but the durable adapter must use its authoritative persistence clock for lease decisions. A lease duration is a bounded operational policy, not a guarantee that domain execution finishes before expiry.

This increment is orchestration code only. No production database adapter, renewal scheduler, recovery worker, or domain outbox integration is included. It does not provide exactly-once execution.


## M0.8.11 service integration (opt-in)

`CapabilityInvocationService` now has a constructor accepting `LeasedInvocationIdempotencyPort`. In this mode, PROPOSE/EXECUTE operations are routed through `LeasedCapabilityDispatcher`; READ remains outside idempotency. The legacy constructor accepting `InvocationIdempotencyPort` is retained temporarily for source compatibility and migration. New deployments should use the leased constructor only when backed by a durable adapter that satisfies the atomic fencing contract.

Focused service tests verify lease acquisition, dispatch-start marking, completion, replay without a second domain call, recovery-required blocking, and unknown-outcome marking after a dispatch failure. These tests use a deterministic in-memory fake and do not prove cross-process atomicity, persistence, or crash recovery.

The leased path is not a production-ready default: no durable database adapter or recovery worker is included. The dispatcher also needs a production audit integration that records the actual lease decision before domain dispatch; do not interpret absence of an audit event as evidence that no dispatch occurred. The legacy constructor should be removed only after all callers migrate and the durable adapter is contract-tested.


## M0.8.12 PostgreSQL store design

The first durable reference-store target is PostgreSQL, isolated in an optional adapter rather than added to transport-neutral core/contracts. The design is documented in [POSTGRES-INVOCATION-STORE.md](POSTGRES-INVOCATION-STORE.md).

The key uniqueness rule is `(tenant_id, idempotency_key)`; capability, operation, and fingerprint are immutable binding metadata. Reusing a tenant key for another capability, operation, or payload is a conflict. A matching completed record replays; a live claim remains in progress; an expired post-dispatch claim requires authoritative reconciliation and is never blindly reacquired.

The proposed adapter must use database transactions/row locking or equivalent atomic compare-and-set, database time, and monotonically increasing fencing tokens. Domain-side transaction/outbox idempotency remains mandatory. The schema design is not an implementation and does not establish production durability.

Before enabling a PostgreSQL adapter, add a dispatcher lifecycle audit hook that records the actual acquisition decision. The acquired event must be durably accepted before dispatch; audit failure blocks dispatch. Terminal audit failure after domain commit must not trigger redispatch.


## M0.8.13 implementation update — truthful lease-decision audit

The lease dispatcher now accepts a decision-audit callback and invokes it immediately after the idempotency store returns its actual acquisition decision, before any lease transition or domain dispatch. The service maps ACQUIRED, COMPLETED, IN_PROGRESS, CONFLICT, and RECOVERY_REQUIRED to explicit idempotency audit outcomes. RECOVERY_REQUIRED is now a distinct audit outcome rather than being collapsed into a generic failure.

If audit append fails after ACQUIRED, the dispatcher exits before persisting DISPATCH_STARTED and before calling the domain adapter. The claim remains CLAIMED_NOT_DISPATCHED for safe reconciliation/expiry handling; it is not incorrectly marked OUTCOME_UNKNOWN. A completed replay is audited as REPLAYED and never invokes domain code. Terminal dispatch audit remains separate: failure to append a terminal event after a domain commit must not cause redispatch.

This closes the missing truthful pre-dispatch audit hook for the leased in-process path. It does not provide a durable audit implementation, PostgreSQL lease adapter, recovery worker, or cross-system exactly-once guarantee. Production enablement remains gated on those components and domain-side idempotency/outbox enforcement.
