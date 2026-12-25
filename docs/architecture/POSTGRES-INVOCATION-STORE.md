# PostgreSQL Invocation Store Design

## Status

M0.8.14 implementation slice. The optional `adapters/postgres` module now contains a JDBC lease-store implementation and a V1 schema migration. It does **not** yet include a migration runner, real-PostgreSQL integration/concurrency tests, a recovery worker, durable audit storage, or production enablement.

The contracts and core remain Java 21 and infrastructure-neutral. PostgreSQL belongs in a separate optional adapter module in a later increment.

## Ownership and identity

The database enforces one idempotency key per tenant, not one key per capability/operation:

- Unique key: `(tenant_id, idempotency_key)`.
- Immutable binding columns: capability ID, operation ID, request fingerprint.
- A request using the same tenant/key with a different capability, operation, or fingerprint is `CONFLICT`.
- A matching completed request returns the stored result.
- A matching active request returns `IN_PROGRESS`.
- An expired claim that crossed the dispatch boundary returns `RECOVERY_REQUIRED`, never a fresh dispatch.

This deliberately prevents a caller from reusing one tenant key in a different operation namespace and accidentally receiving a second mutation.

## Proposed record

A PostgreSQL table should persist:

| Column | Purpose |
| --- | --- |
| tenant_id, idempotency_key | Unique tenant-scoped caller identity |
| capability_id, operation_id | Immutable request binding |
| request_fingerprint | SHA-256 canonical request binding |
| claim_id | Opaque owner/attempt identifier |
| fencing_token | Monotonically incremented ownership generation |
| state | CLAIMED_NOT_DISPATCHED, DISPATCH_STARTED, OUTCOME_UNKNOWN, COMPLETED |
| lease_expires_at | Database-clock lease deadline |
| result_json | Durable replay result, only for COMPLETED |
| created_at, updated_at, completed_at | Operational lifecycle timestamps |
| record_version | Optimistic transition/version guard |

Use a primary key for the row and a unique constraint on `(tenant_id, idempotency_key)`. Do not make capability or operation part of the unique key. Store result JSON as a versioned, bounded envelope; do not persist arbitrary Java serialization or class names.

## Atomic transitions

Every owner-only update compares the complete ownership tuple: tenant/key, capability, operation, fingerprint, claim ID, fencing token, expected state, and record version.

1. **Acquire:** insert a new claim or lock the existing row. Matching COMPLETED returns replay. Binding mismatch returns CONFLICT. A live claim returns IN_PROGRESS. An expired pre-dispatch claim may be transferred only in one transaction that increments the fence and replaces claim ID/lease. Any post-marker/unknown expired claim returns RECOVERY_REQUIRED.
2. **Mark dispatch started:** compare-and-set CLAIMED_NOT_DISPATCHED to DISPATCH_STARTED and commit before calling the domain service.
3. **Mark unknown:** compare-and-set the current owner to OUTCOME_UNKNOWN. Never delete or reset the claim to make retries easy.
4. **Complete:** compare-and-set the current owner to COMPLETED and persist the bounded result atomically.
5. **Renew:** compare-and-set the current owner and expected state, with a bounded extension. Use database time for lease decisions.
6. **Recover:** scan expired claims in bounded batches. Reconcile only against authoritative domain idempotency/outbox evidence. COMMITTED stores the authoritative result; NOT_COMMITTED permits a new fenced owner only after an atomic invalidation; UNKNOWN remains unresolved/manual review.

Use row locks or equivalent serializable/unique-conflict handling so simultaneous acquisitions cannot both succeed. A JVM lock, process-local map, or client-generated counter is not a fencing mechanism.

## Transaction and failure rules

- The lease store transaction must commit the dispatch marker before external domain dispatch.
- The domain service must independently enforce the same `InvocationIdentity` and `RequestFingerprint` atomically with its own transaction/outbox.
- A timeout, lost response, worker crash, or expired lease does not prove non-commit.
- A crash after domain commit but before AI result persistence is resolved by querying the authoritative domain idempotency record/outbox and storing its result.
- Never claim exactly-once behavior across the two transaction boundaries.
- Keep approval consumption coordinated with its owning workflow/domain transaction; this store does not own approvals.
- Store no prompt, raw request payload, bearer token, approval secret, or idempotency key in logs. The idempotency key is persisted only as an opaque indexed value and must be redacted from telemetry.

## Audit boundary

The leased dispatcher now emits a truthful pre-dispatch callback for ACQUIRED, REPLAYED, IN_PROGRESS, CONFLICT, and RECOVERY_REQUIRED after the store decision. The invocation service maps these to structured audit events; callback failure after ACQUIRED blocks the dispatch marker/domain call. This is only as durable as the injected audit implementation. A durable audit adapter and operational reconciliation remain required before production enablement.

## Adapter acceptance tests

The PostgreSQL adapter must prove, using a real PostgreSQL instance (prefer Testcontainers):

- many concurrent same-tenant/same-key acquisitions yield exactly one owner;
- same tenant/key with changed capability, operation, or fingerprint conflicts;
- different tenants may independently use the same key;
- completed replay returns the exact versioned result;
- stale claim ID/fencing token/state/version cannot renew, mark, complete, or overwrite;
- a pre-dispatch expired claim can be transferred with a higher fence;
- post-dispatch expiry never permits dispatch without authoritative reconciliation;
- recovery is idempotent and bounded;
- database time, not caller time, governs expiry;
- result-size and retention policies are enforced.

No production use is permitted until these tests, domain-side idempotency/outbox integration, audit lifecycle integration, migration/backup/retention policy, and operational metrics are in place.


## M0.8.14 implementation notes

`PostgresLeasedInvocationIdempotencyStore` implements the lease port using JDBC transactions and `SELECT ... FOR UPDATE` for acquisition serialization. New rows begin at fence 1; expired pre-dispatch rows transfer ownership by incrementing the database fence and replacing the claim ID. Expired post-dispatch/unknown rows return `RECOVERY_REQUIRED`. Owner transitions compare tenant/key, capability, operation, fingerprint, claim ID, fencing token, and expected state.

The adapter uses PostgreSQL `clock_timestamp()` for lease decisions and ignores the caller clock argument. Result output is persisted as bounded text to preserve the exact returned JSON representation. The adapter expects the host to apply `V1__invocation_lease.sql` through its chosen migration runner; no Flyway/Liquibase runtime is forced into the module.

This implementation is not yet production-approved. The next gate is real PostgreSQL integration testing (including concurrent acquisition and stale-fence rejection), then recovery/reconciliation and durable audit integration. Domain-side idempotency/outbox remains mandatory.

## M0.8.15 recovery implementation

PostgresInvocationRecoveryStore implements InvocationRecoveryPort using bounded database-time scans and ownership-tuple compare-and-set reconciliation.

- Expired DISPATCH_STARTED and OUTCOME_UNKNOWN rows are candidates; pre-dispatch claims remain eligible for ordinary fenced lease transfer.
- COMMITTED stores the authoritative result and transitions the row to COMPLETED, preserving exact result text for replay.
- NOT_COMMITTED replaces the claim ID, increments the fencing token, and returns the row to expired CLAIMED_NOT_DISPATCHED; the next normal acquisition must obtain a fresh lease before dispatch.
- UNKNOWN leaves the row unresolved and returns MANUAL_REVIEW_REQUIRED.
- A stale candidate or a second worker loses the compare-and-set and receives STALE_CLAIM.

The recovery adapter does not query domain systems or decide outcomes. The supplied outcome must be backed by the owning Numou service's durable transaction/outbox evidence. The current invocation handoff still requires the domain adapter to enforce the same tenant-scoped idempotency identity atomically with its transaction. Do not enable mutation retries until that domain contract is implemented and stale in-flight calls are prevented from committing after a newer fencing generation. Fencing in this PostgreSQL table alone cannot fence a remote domain service.
