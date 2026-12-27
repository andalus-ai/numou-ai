# Finance Accounting Adapter Boundary

## Purpose

The optional `adapters/finance-accounting` module connects the Numou AI
capability invocation contract to a Finance-owned integration gateway. It
contains no accounting domain model, journal rules, tenant resolver, persistence,
or transaction implementation.

## Inspected Finance public boundary

The current `numou-finance` repository exposes
`AccountingCommandService` for invoice creation, payment recording, and
journal posting. `PostJournalEntryCommand` carries tenant and ledger identifiers
and source type/source ID. The application also exposes
`AccountingScopeProvider`, whose contract requires tenant, company, ledger,
and fiscal period to be resolved from verified server-side context.

The journal posting persistence boundary documents atomic journal, balance,
outbox, and source-idempotency persistence through
`JournalPostingUnitOfWork`. Migration V17 binds a source identity to a
request fingerprint. These are useful foundations, but the currently inspected
public command API does not accept Numou AI's invocation identity, fingerprint,
or fencing token as a single explicit mutation context. A source ID is not a
substitute for a monotonic fencing generation.

## Required Finance-owned gateway implementation

Implement `FinanceAccountingGateway` in a Finance-owned adapter or separately
versioned integration artifact. It must:

1. Call only Finance public application services/ports; never reach into
   Finance persistence repositories from Numou AI.
2. Resolve tenant, company, ledger, and fiscal period from trusted Finance
   execution context. Never trust tenant or ledger values in model-produced
   input JSON.
3. Re-authorize each read and mutation using current Finance/Numou Security
   policy. Numou AI authorization is an additional gate, not a replacement.
4. For PROPOSE, return a non-mutating validated preview.
5. For EXECUTE, atomically bind tenant, idempotency key, capability, operation,
   and request fingerprint; reject changed-payload key reuse and stale fencing
   generations; persist the business mutation, replay result, and outbox record
   in the same Finance transaction.
6. Preserve Finance's own accounting invariants, period locks, SoD/approval
   rules, audit, and outbox lifecycle.
7. Propagate deadline/cancellation as cooperative controls without treating
   cancellation as rollback evidence.

## Safety status

The adapter refuses mutating calls unless a positive durable fencing token,
matching tenant-scoped identity, and fingerprint are present. This is a local
fail-closed check only. It does not prove that Finance enforces fencing or
atomic idempotency. Until the Finance-owned gateway and integration tests
prove the transaction contract above, do not enable Finance AI mutations in
production. READ integration can be enabled only when the gateway independently
resolves trusted Finance scope and authorization.

## Contract tests required at the Finance boundary

- tenant mismatch and missing trusted scope are denied;
- caller/model tenant and ledger fields cannot override trusted scope;
- same identity and fingerprint replay the stored result;
- same identity with a different fingerprint conflicts;
- stale fencing generations are rejected transactionally;
- business mutation, idempotency record, and outbox event commit or roll back
  together;
- uncertain outcomes are reconciled from Finance-owned transaction/outbox
  evidence and are never retried on lease expiry alone.
