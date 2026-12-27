# Numou AI

> The intelligence platform for the Numou ecosystem, powered by the Andalus agentic runtime.

Numou AI connects Numou's modular business capabilities to governed, context-aware AI agents. It provides domain intelligence, business-agent definitions, capability adapters, and business-specific knowledge while delegating generic agent execution and orchestration to [Andalus](https://github.com/andalus-ai/andalus).

## Ecosystem boundary

- **Numou** owns business domains, records, transactions, domain rules, and authoritative business workflows.
- **Andalus** owns generic agent execution, model/provider orchestration, runtime memory and retrieval primitives, tools execution infrastructure, workflow integration, guardrails, human approval infrastructure, and observability.
- **Numou AI** owns Numou-specific intelligence: domain context, business-agent definitions, capability discovery and adapters, business knowledge projections, AI-facing policies, and governed business automation.

Numou AI must extend these systems through stable contracts. It must not fork or duplicate Numou domain logic or reimplement Andalus runtime capabilities.

## Architectural principles

1. **Andalus is the execution substrate.** Integrate through supported Framework/Runtime APIs and published artifacts; do not copy Andalus implementation modules into this repository.
2. **Numou remains the system of record.** AI-generated answers, summaries, recommendations, and proposed actions are not authoritative business records until accepted through the owning Numou capability.
3. **Capability-oriented and optional.** Finance, Commerce, CRM, Workforce, Supply Chain, Logistics, Identity, Security, Access Control, Documents, Construction, and other domain integrations are independently composable.
4. **Contract-first integration.** Use versioned APIs, events, tool schemas, and capability manifests. Never couple to another repository's internal packages or persistence model.
5. **Authorization is external to reasoning.** Every read and write is authorized against the caller, tenant, resource, action, and current policy at execution time. An agent's prompt or role never grants permission.
6. **Human control for consequential actions.** Financial postings, payments, access-control changes, identity/security changes, external communications, and other high-impact operations require explicit policy evaluation and approval where configured.
7. **Tenant isolation by construction.** Tenant and subject context must be propagated and validated across sessions, retrieval, memory, tools, events, and asynchronous execution.
8. **Provider-neutral and deployment-flexible.** Do not make a single model provider, vector store, database, or deployment topology mandatory.
9. **Auditable and reversible.** Preserve provenance, decision traces, tool-call outcomes, approvals, idempotency, and correlation identifiers without logging secrets or unnecessary personal data.

## Initial architecture

See [Architecture Overview](docs/architecture/OVERVIEW.md) for repository boundaries, integration flow, proposed module map, and phased delivery.

See [Deployment Modes](docs/architecture/DEPLOYMENT-MODES.md) for embedded plugin, standalone service, native gRPC, MCP, hybrid deployment, optional module boundaries, and shared integration rules.

See [Andalus Integration Audit](docs/architecture/ANDALUS-INTEGRATION-AUDIT.md) for verified SDK, plugin, gRPC, MCP, lifecycle, security, and compatibility findings.

See [Agent Transport Contract Gaps](docs/architecture/AGENT-TRANSPORT-CONTRACT-GAPS.md) for the REST/SDK/gRPC execution contract mapping, missing run semantics, security context, and upstream work.

See [Integration Contracts](docs/architecture/INTEGRATION-CONTRACTS.md) for the transport-neutral context, capability, tool/action, invocation, approval, error, and compatibility contracts shared by embedded, gRPC, MCP, and HTTP adapters.

See [Core Contract Design](docs/architecture/CORE-CONTRACT-DESIGN.md) for implementation-oriented module boundaries, application ports, execution/event semantics, error taxonomy, and M0.3 acceptance criteria.

See [Technology and Dependency Audit](docs/architecture/TECHNOLOGY-DEPENDENCY-AUDIT.md) for the inspected Andalus Maven/Java/Quarkus baseline, artifact publication gaps, proposed independent Numou AI reactor, and adapter dependency gates.\n\nSee [Finance Accounting Adapter Boundary](docs/architecture/FINANCE-ACCOUNTING-ADAPTER.md) for the first optional domain adapter, inspected Finance APIs, and the remaining domain-side fencing/idempotency requirements.

## Development

Read [AGENTS.md](AGENTS.md) before making changes. The independent Maven reactor contains Java 21 `numou-ai-contracts` and `numou-ai-core`, plus optional `numou-ai-postgres-adapter` and `numou-ai-finance-accounting-adapter` modules. PostgreSQL dependencies and persistence code are isolated from contracts/core; the adapter does not run migrations automatically. Optional runtime adapters must remain isolated and may use a higher Java baseline when required by their upstream runtime.

Build the current foundation with `mvn clean verify` from the repository root. A Maven Wrapper is not yet committed; CI currently uses the runner-provided Maven installation. Add the wrapper after pinning and verifying the Maven distribution version.

## Capability foundation (M0.6)

The initial capability foundation is implemented in the existing `contracts` and `core` modules:

- Validated capability/operation IDs and strict `MAJOR.MINOR.PATCH` versions.
- Immutable manifests with required/optional dependencies and operation descriptors.
- Operation kinds (`READ`, `PROPOSE`, `EXECUTE`), risk metadata, required permission identifiers, and approval-policy references.
- A transport-neutral registry port and deterministic in-memory implementation.
- Explicit registration enablement; disabled capabilities are not discoverable or resolvable.
- Required dependency availability is evaluated transitively. Missing required dependencies, incompatible versions, duplicate IDs, and dependency cycles fail registration.
- HIGH/CRITICAL EXECUTE descriptors require an approval-policy reference.

The registry does not authenticate callers or authorize operations. Required permission identifiers are descriptive policy inputs only. Every invocation must still be authorized by the owning Numou service using trusted subject, tenant, resource, action, and current policy context.

See [Capability Foundation](docs/architecture/CAPABILITY-FOUNDATION.md) for the contract and lifecycle rules. The in-memory registry is a composition/testing implementation, not a distributed registry or durable store.

## Capability invocation and authorization boundary (M0.7)

The core now includes a capability invocation service with separate ports for current authorization, approval verification, and domain operation dispatch. Invocation resolves only enabled capabilities, requires a complete request context, authorizes before dispatch, and fails closed when authorization or approval cannot be established.

READ, PROPOSE, and EXECUTE dispatch through distinct domain adapter methods. HIGH/CRITICAL EXECUTE operations require an approval-policy reference and an authoritative APPROVED result before dispatch. The invocation layer does not own business transactions, create approval records, or implement Numou Security policy.

See [Capability Invocation and Authorization](docs/architecture/CAPABILITY-INVOCATION-AUTHORIZATION.md).

See [Invocation Reliability and Contract Validation](docs/architecture/INVOCATION-RELIABILITY.md) for the M0.8 implementation plan and production acceptance criteria.

## Status

The Java 21 Maven foundation now contains transport-neutral execution and capability contracts, core application ports, an in-memory capability registry, and a guarded capability invocation service. An optional PostgreSQL module now provides the first JDBC-backed fenced invocation lease store and V1 schema, with Testcontainers integration tests in progress. The Finance Accounting adapter is a guarded gateway boundary; a Finance-owned gateway implementation, end-to-end authorization/fencing/idempotency/outbox evidence, Andalus runtime adapter, recovery worker, durable audit adapter, distributed capability registry, and standalone deployment modules remain incomplete.


### Optional PostgreSQL invocation store

The `adapters/postgres` module provides `PostgresLeasedInvocationIdempotencyStore` for durable tenant-scoped mutation leases. Apply `adapters/postgres/src/main/resources/db/migration/V1__invocation_lease.sql` using the host application's migration runner, configure a PostgreSQL-backed `DataSource`, and inject the adapter through the lease-aware invocation-service constructor. Do not use it in production until real PostgreSQL concurrency/fencing tests, recovery integration, durable audit, and domain-side transaction idempotency/outbox are verified.


PostgreSQL invocation recovery is implemented in the optional adapter through `PostgresInvocationRecoveryStore`. It supports bounded expiry scans and CAS reconciliation for authoritative COMMITTED, NOT_COMMITTED, and UNKNOWN outcomes. This does not itself connect to Numou domain outboxes or authorize mutation retries; domain-side idempotency/outbox and stale-call fencing remain required.


### Domain mutation handoff

The leased dispatcher propagates tenant-scoped `InvocationIdentity`, canonical `RequestFingerprint`, and the durable lease fencing generation to domain adapters. See `docs/architecture/DOMAIN-MUTATION-HANDOFF.md` for the required domain-owned transaction, idempotent replay, outbox, and stale-generation protocol. This is a handoff contract only; concrete domain adapters still need implementation and integration evidence before production mutation retries are enabled.
