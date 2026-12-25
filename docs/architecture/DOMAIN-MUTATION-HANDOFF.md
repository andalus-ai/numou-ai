# Domain mutation handoff

## Purpose

Numou AI coordinates a capability invocation. The owning Numou domain service remains the authority for business validation, authorization, state transitions, and transaction commit. The invocation metadata below is a replay/fencing protocol, not a permission grant.

## Metadata passed to domain adapters

For PROPOSE and EXECUTE, the core invocation now carries:

- `InvocationIdentity`: trusted tenant ID, capability ID, operation ID, and opaque idempotency key.
- `RequestFingerprint`: SHA-256 of the trusted canonical invocation envelope, including relevant capability/operation/schema versions and canonical input.
- `fencingToken`: positive monotonically increasing lease generation from the durable lease store.

READ operations carry no identity, fingerprint, or fencing token. A fencing token of zero on a mutating invocation means the caller is using the legacy non-leased path; it is not safe for production mutation dispatch.

The domain adapter must forward all three values to the owning domain service over its authenticated public API. It must not derive tenant or subject from the model, trust the fingerprint as validation, or use the fencing token as authorization.

## Required domain transaction protocol

Each owning domain service must implement this protocol in its own persistence boundary before mutation retries are enabled:

1. Begin the domain transaction and resolve the authenticated tenant/subject from trusted ingress context.
2. Lock or atomically claim a domain-owned idempotency row uniquely keyed by tenant ID + idempotency key.
3. Bind that row to capability ID, operation ID, and request fingerprint. A different binding is a conflict.
4. Compare the supplied fencing token with the highest accepted generation for that identity. Reject lower/stale generations.
5. If the same identity/fingerprint is already committed, replay the stored result without applying the mutation again.
6. Apply domain authorization and business invariants, perform the business mutation, persist the result and outbox event, and mark the idempotency record committed in the same transaction.
7. Commit once. A retry/replay must return the committed result and must not emit a second business effect or outbox event.

The idempotency row, fencing comparison, business write, result, and outbox record must be transactionally coordinated. A separate best-effort cache or an AI-side database record is insufficient.

## Recovery and fencing rules

- A lease expiry, process timeout, client disconnect, or missing response does not prove that a domain transaction did not commit.
- `COMMITTED` reconciliation requires authoritative domain evidence and the exact committed result.
- `NOT_COMMITTED` requires evidence that no domain transaction committed and that no older in-flight transaction can still commit. If the domain cannot prove both, return `UNKNOWN` and keep the invocation unresolved.
- The domain service must reject a stale fencing generation even if the old worker resumes after a newer generation is accepted.
- The recovery adapter's local fence does not automatically fence a remote domain service. The domain service must persist and enforce its own highest accepted generation under the same transaction/locking boundary as the business mutation.
- Never automatically retry mutations after an unknown outcome. Require reconciliation or manual review.

## Rollout gate

The core now propagates the lease fencing token to the domain operation port, and tests verify that the tenant-scoped identity and token reach the adapter. This is only the handoff contract. No concrete Finance, Commerce, Construction, or other domain adapter has yet been proven to implement the domain transaction protocol above. Keep production mutation dispatch disabled until each adapter has contract/integration tests for tenant isolation, duplicate replay, changed-payload conflict, stale-fence rejection, outbox uniqueness, and concurrent recovery.
