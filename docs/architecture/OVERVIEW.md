# Numou AI Architecture Overview

## 1. Purpose

Numou AI makes the Numou ecosystem intelligent by connecting its business capabilities to governed AI experiences and agents. It is not a second ERP, a replacement workflow engine, or a generic agent runtime.

The integration has three owners:

| System | Owns |
|---|---|
| Numou ecosystem | Authoritative business domains, transactions, business invariants, tenant/identity/security context, and domain APIs/events |
| Andalus Framework + Runtime | Generic agent contracts and execution, provider/model orchestration, runtime tools, generic orchestration, memory/retrieval infrastructure, workflow execution adapters, guardrails, HITL, sandboxing, and runtime observability |
| Numou AI | Numou-specific domain intelligence, capability adapters, business-agent definitions, domain knowledge projections, AI-facing policies, and cross-domain business experiences |

Andalus Runtime's existing architecture already documents agent execution, orchestration, model routing/catalog lifecycle, memory, RAG, graph/knowledge, MCP/tools, guardrails, HITL, workflow integration, and observability. Numou AI must reuse these rather than implement competing engines.

## 2. Logical architecture

```text
User / Numou product / API
          |
          v
Numou AI experience and application API
          |
          v
Numou AI domain intelligence
  - capability discovery and manifests
  - domain context and knowledge projections
  - business agents and skills
  - business tool definitions/adapters
  - AI policy mapping and action plans
          |
          +--------------------------+
          |                          |
          v                          v
Numou capability APIs/events     Andalus Framework + Runtime
  - Identity / Tenancy             - agent execution
  - Security / Access Control     - model/provider routing
  - Finance                       - orchestration
  - Commerce / POS                 - memory and retrieval
  - CRM / Customer                 - MCP/tool execution
  - Workforce                     - workflow integration
  - Supply Chain / Logistics       - guardrails and HITL
  - Document / Construction       - observability
          |                          |
          +------------+-------------+
                       |
                       v
          Governed business action boundary
          - current authorization
          - tenant/resource validation
          - domain validation
          - approval where required
          - idempotency and audit
                       |
                       v
             Authoritative Numou services
```

The diagram is logical, not a mandated deployment topology. Numou AI may run embedded in a Numou application, as a standalone service, or as a separately scaled service. The integration contracts must work across process and network boundaries.

## 3. Ownership boundaries

### Andalus owns generic agent infrastructure

Reuse Andalus for:
- Agent lifecycle and execution pipeline.
- Generic orchestration and coordination.
- Model/provider catalogs, capability matching, routing, budgets, and fallback policy.
- Generic tool execution, MCP integration, sandboxing, and execution budgets.
- Generic memory/context and RAG/vector/graph runtime primitives.
- Workflow backend integration, including Gamelan adapters where appropriate.
- Generic guardrails, human-task/approval infrastructure, tracing, metrics, and runtime diagnostics.

A missing capability must be confirmed against both the Framework contracts and active Runtime reactor before designing an adapter or upstream change. The README is not a substitute for source and test inspection.

### Numou owns business truth

Numou capability services own:
- Business entities, IDs, aggregates, invariants, and transaction boundaries.
- Business calculations and deterministic validation.
- Tenant, identity, and authorization decisions.
- Domain events, audit records, and authoritative persistence.
- Execution of business operations after authorization and any required approval.

### Numou AI owns domain intelligence

Numou AI owns:
- Capability manifests and discovery of enabled Numou domains.
- Mapping domain APIs/events into AI-safe context and tool contracts.
- Business-specific agents, skills, instructions, and task decomposition.
- Domain knowledge schemas, ontology mappings, and rebuildable knowledge projections.
- Business-specific policy mapping and approval requirements.
- Cross-domain reasoning and recommendations that compose existing Numou capabilities.
- AI-specific APIs, sessions, interaction experiences, and provenance.

Numou AI must not become a shadow database for Finance, CRM, Commerce, or other domains.

## 4. Integration contract baseline

The transport-neutral contract baseline is defined in [Integration Contracts](INTEGRATION-CONTRACTS.md). All deployment modes must share the same application semantics, validated caller context, capability manifests, tool/action authorization, durable execution lifecycle, approval rules, and error model. Transport adapters may translate protocols but must not fork business logic or bypass Numou authorization.

## 5. Proposed module map

These are candidate boundaries. Create modules only after the inventory proves ownership and a concrete first use case.

### Platform foundation

| Candidate module | Responsibility |
|---|---|
| `numou-ai-contracts` | Versioned Numou AI request, response, context, capability, and action-plan contracts |
| `numou-ai-core` | Domain-neutral Numou AI application abstractions; no generic agent engine |
| `numou-ai-andalus` | Adapter to supported Andalus Framework/Runtime APIs |
| `numou-ai-api` | Public HTTP/gRPC/API surface and transport DTOs |
| `numou-ai-app` | Composition root and deployable application, if a standalone service is needed |

### Intelligence capabilities

| Candidate module | Responsibility |
|---|---|
| `numou-ai-capability` | Capability manifests, discovery, enablement, and compatibility |
| `numou-ai-context` | Tenant-scoped business context assembly and provenance |
| `numou-ai-knowledge` | Numou domain ontology and rebuildable business knowledge projections |
| `numou-ai-agents` | Business agent definitions, catalog, and lifecycle configuration |
| `numou-ai-tools` | Numou business tool contracts, schemas, and adapters |
| `numou-ai-policy` | Business AI policy mapping, risk classification, and approval requirements |
| `numou-ai-experience` | Assistant/session/conversation application services, if not owned by a separate product |

### Optional domain packs

Potential independent modules include `numou-ai-finance`, `numou-ai-commerce`, `numou-ai-crm`, `numou-ai-workforce`, `numou-ai-supply-chain`, `numou-ai-logistics`, `numou-ai-document`, and `numou-ai-construction`.

Each pack should contain only its domain-specific agents, context mappings, knowledge projections, tool adapters, and policy mappings. It must call the owning Numou capability API for business reads and writes. Do not create a separate AI module for every domain until a useful, independently testable capability exists.

## 6. Security and governance model

The AI layer is never an authorization authority.

1. Authenticate the human or service principal through Numou's identity boundary.
2. Resolve tenant context through Numou tenancy.
3. Resolve permissions through Numou security/access-control policy for the specific resource and action.
4. Give the agent only the narrow tools and data scope allowed for the session.
5. Re-authorize at execution time; do not trust earlier prompt context or cached permission claims for writes.
6. Validate the proposed operation in the owning Numou domain service.
7. Request human approval for configured high-impact actions.
8. Execute with idempotency and durable audit/correlation metadata.
9. Return a result that distinguishes completed, rejected, pending approval, and failed operations.

For physical access-control operations (room/area/card/biometric/device), AI may explain, summarize, recommend, or prepare a change request. The Access Control capability remains the authority for device state, access decisions, enrollment, and command execution.

## 7. Tenant-aware context and memory

Keep separate:
- Conversation history and user preferences.
- Agent working memory and execution checkpoints.
- Business knowledge projections and retrieval indexes.
- Authoritative Numou domain records.

Every persisted object and retrieval request must carry tenant and subject scope where applicable. Define retention, deletion, export, provenance, encryption, and access-control behavior. Never use cross-tenant retrieval as a fallback. Indexes must be rebuildable from authorized source APIs/events.

## 8. Integration patterns

Use the least-coupled pattern that satisfies the use case:

- Synchronous APIs for validated reads and commands requiring immediate outcomes.
- Domain events for projections, knowledge refresh, and asynchronous reactions.
- Outbox/inbox and idempotent consumers for reliable event processing.
- Andalus tools/adapters for agent access to approved business operations.
- Gamelan or another existing Numou workflow capability for durable business workflows; do not create a parallel workflow engine in Numou AI.
- Human approval through the supported Andalus HITL infrastructure, with the final business authorization and validation still performed by Numou.

Never expose unrestricted database queries or generic SQL tools to agents.

## 9. Delivery phases

| Phase | Outcome | Exit criteria |
|---|---|---|
| M0 — Discovery and ownership | Inventory Andalus APIs/modules and Numou domain contracts | Ownership matrix, compatibility baseline, duplication audit, first use case selected |
| M1 — Contracts and adapter spike | Minimal Numou AI ↔ Andalus integration | Compileable adapter, versioned contracts, one end-to-end read-only agent test |
| M2 — Capability foundation | Capability manifests, tenant-aware context, safe tool registry | Optional module loading, authorization and tenant isolation tests |
| M3 — First domain intelligence | One complete domain pack, preferably a read-only use case first | Grounded answers with source provenance, evaluation set, latency/cost telemetry |
| M4 — Governed actions | Preview, validation, approval, idempotent execution | Denial/approval/replay tests; no unauthorized side effects |
| M5 — Additional domain packs | Finance, Commerce, CRM, Workforce, Supply Chain, Logistics, etc. | Each pack independently buildable and contract-tested |
| M6 — Production readiness | Operations, evaluation, deployment and lifecycle controls | SLOs, observability, security review, disaster/replay testing, documented upgrades |

## 10. First vertical slice

Start with one read-only assistant over one Numou capability rather than building a large agent catalog.

Suggested flow:
1. A user asks a business question in a tenant-scoped Numou application.
2. Numou AI resolves the enabled capability and authorized data scope.
3. Andalus executes a domain agent using a narrowly scoped read tool.
4. The adapter calls the Numou capability's public API.
5. The response includes source references, timestamps/freshness, and uncertainty.
6. The user receives an answer; no business mutation occurs.

Choose the first domain only after reviewing current API maturity and testability. Finance is strategically valuable, but it should not be selected until its authoritative read APIs and tenant/authorization contracts are verified.

## 11. Compatibility and release policy

- Pin a tested Andalus Framework/Runtime release pair; do not bind to the moving main branch.
- Maintain an explicit compatibility matrix and contract tests.
- Prefer additive, versioned contracts and documented migrations.
- Keep Numou AI independently buildable and deployable.
- Avoid mandatory dependencies on every Numou domain or every Andalus optional runtime module.
- Do not claim integration complete until a real end-to-end test passes against the selected published artifacts and a representative Numou capability.
