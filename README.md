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

See [Technology and Dependency Audit](docs/architecture/TECHNOLOGY-DEPENDENCY-AUDIT.md) for the inspected Andalus Maven/Java/Quarkus baseline, artifact publication gaps, proposed independent Numou AI reactor, and adapter dependency gates.

## Development

Read [AGENTS.md](AGENTS.md) before making changes. The initial independent Maven reactor now contains `numou-ai-contracts` and `numou-ai-core`, both targeting Java 21 and intentionally free of Andalus, Quarkus, gRPC, and MCP implementation dependencies. Optional runtime adapters must remain isolated and may use a higher Java baseline when required by their upstream runtime.

Build the current foundation with `mvn clean verify` from the repository root. A Maven Wrapper is not yet committed; CI currently uses the runner-provided Maven installation. Add the wrapper after pinning and verifying the Maven distribution version.

## Status

The initial Java 21 Maven foundation is implemented: `contracts` contains the first transport-neutral execution value types, and `core` contains the first execution application port. Andalus adapters, domain packs, and standalone deployment modules remain planned and are not yet implemented.
