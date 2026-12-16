# Native Andalus Integration and Protocol Strategy

## Decision

Numou AI and Andalus are first-party ecosystem projects. Their preferred integration is:

1. Direct native SDK/API integration when hosted in the same process and supported by the runtime lifecycle.
2. Andalus-owned gRPC APIs when deployed as separate services.
3. MCP for interoperability with external agents, clients, and third-party ecosystems.

This is a deployment choice, not three independent implementations. All transports must map to the same versioned capability and execution contracts.

## 1. Integration modes

### A. In-process native integration

Use supported Andalus public Framework/Runtime APIs or a published Java SDK when Numou AI and Andalus are hosted in the same JVM.

Benefits: avoids network hops and serialization, preserves typed Java APIs and reactive execution, and simplifies local development.

Constraints:
- Do not depend on Andalus internal packages or implementation classes.
- Do not create a second runtime lifecycle or initialize competing copies of shared runtime services.
- Respect the host's CDI, configuration, security, tenant context, shutdown, and transaction boundaries.
- Keep this mode optional; Numou AI must also work against a remote Andalus deployment.

### B. Native gRPC service integration

Use Andalus-owned gRPC APIs when Numou AI and Andalus are separate processes or independently deployed services.

Benefits: typed Protobuf contracts and generated clients; HTTP/2 multiplexing and streaming; explicit service boundaries and independent scaling; language-neutral access.

Constraints:
- gRPC is not automatically lower latency in every deployment; measure payload size, connection reuse, streaming behavior, and network topology.
- Use persistent channels, deadlines, bounded message sizes, backpressure, retries only for safe/idempotent operations, and explicit cancellation.
- Propagate authenticated subject, tenant, scopes/claims, correlation IDs, trace context, and idempotency keys using a documented metadata/envelope strategy.
- Never accept tenant or actor identity as trusted merely because it appears in request metadata. Authenticate the service and validate delegated user context.
- Keep protobuf contracts versioned and backward compatible. Avoid leaking internal Java types into protobuf definitions.
- Do not expose arbitrary Java serialization, generic reflection invocation, unrestricted SQL, or unrestricted method dispatch.

### C. MCP interoperability

Keep MCP as a first-class integration surface for external AI clients and agents, third-party frameworks, developer tools, and ecosystem extensions.

MCP is an interoperability boundary, not the internal source of truth for business operations. MCP tools should call the same authorized application services and capability adapters as native gRPC tools. Do not maintain separate business logic or permission rules for MCP.

## 2. Ownership

- Andalus owns generic agent execution, model/provider orchestration, agent lifecycle, generic orchestration, runtime tools infrastructure, and its native gRPC execution APIs.
- Numou owns business domain services, authoritative data, domain validation, and final business authorization.
- Numou AI owns domain-specific agent definitions, capability discovery, domain context mapping, Numou tool adapters, and business intelligence.
- Numou AI may publish Numou-specific MCP servers/tools, but those must delegate to the same Numou AI application services and Numou domain APIs.

Do not put Numou business-domain contracts in Andalus merely because Andalus provides the transport. Do not put generic agent execution contracts in Numou AI.

## 3. Proposed gRPC API boundaries

These are logical service boundaries to validate against the existing Andalus gRPC API and Framework contracts before implementation. They do not require one deployable per service.

| Service | Responsibility |
|---|---|
| AgentExecutionService | Start, execute, stream, cancel, and resume agent runs |
| AgentCatalogService | Discover agent definitions and runtime capabilities |
| ToolRegistryService | Discover tool schemas and invoke approved tools |
| ContextService | Exchange scoped execution context |
| KnowledgeService | Search and retrieve runtime knowledge |
| WorkflowService | Start and observe durable agent workflows |
| ApprovalService | Create, resolve, and query human approval tasks |
| SessionService | Manage agent session references and lifecycle |
| RuntimeHealthService | Health, readiness, and capability diagnostics |

Before adding these services, inspect existing protobuf definitions, generated APIs, Framework-owned contracts, and Runtime service implementations. Reuse and extend existing service contracts where appropriate. Avoid duplicate service names and overlapping RPCs.

## 4. Canonical request context

Define a transport-neutral execution context in the appropriate canonical contract owner (Andalus Framework for generic runtime context, Numou AI contracts for Numou business context). Map it consistently to gRPC metadata/envelopes and MCP request context.

It should carry, as applicable: authenticated service identity; delegated human subject identity; tenant identifier; authorized scope/claims or a verifiable authorization-context reference; correlation and trace identifiers; session and execution identifiers; idempotency key; locale/timezone; policy and context version references.

Do not treat caller-provided fields as authorization proof. Verify identity and delegated authority at the receiving boundary. Minimize personal and sensitive data in context.

## 5. Tool and action execution model

Keep discovery separate from authorization and execution:

1. Discover a versioned tool/capability manifest.
2. Filter tools for the authenticated principal and tenant.
3. Give the agent only the narrow schemas it needs.
4. Validate tool arguments against the schema.
5. Re-authorize every invocation against current Numou policy.
6. Validate domain invariants in the owning Numou service.
7. Require configured approval for consequential actions.
8. Execute with idempotency and durable audit.
9. Return a typed outcome: completed, rejected, pending approval, retryable failure, or terminal failure.

Agent prompts, model decisions, MCP discovery, and gRPC service identity do not grant business permissions.

## 6. Streaming, reliability, and performance

- Prefer unary RPCs for bounded commands and queries.
- Use server streaming for token/event/run progress when the caller benefits from incremental updates.
- Use bidirectional streaming only when a real interactive protocol requires it.
- Use durable execution IDs and status queries for long-running operations; do not rely on a single open stream as the only record of progress.
- Apply deadlines, bounded retries, exponential backoff with jitter, circuit breakers, connection pooling, and concurrency limits.
- Retry only operations with safe idempotency semantics.
- Support cancellation and distinguish caller disconnect from durable task cancellation.
- Keep payloads bounded; pass references to large artifacts rather than repeatedly transferring full documents.
- Benchmark native in-process, gRPC, and MCP paths using equivalent operations before claiming performance improvements.

## 7. Security

- Authenticate service-to-service connections using TLS and workload identity; use mTLS where supported by the deployment environment.
- Validate delegated end-user identity and tenant context independently of service authentication.
- Enforce least privilege and resource-level authorization at Numou domain boundaries.
- Keep secrets out of protobuf messages, prompts, logs, and tool results.
- Apply rate limits, quotas, payload limits, and audit controls per tenant and principal.
- Treat retrieved documents, tool output, MCP resources, and model output as untrusted data.
- Apply approval and policy controls consistently regardless of transport.

## 8. Compatibility and testing

- Maintain a tested Andalus Framework/Runtime version pair and Numou AI compatibility matrix.
- Publish versioned protobuf definitions and generated client artifacts through the established Andalus release process.
- Add contract tests for compatibility, authorization, tenant propagation, streaming, cancellation, deadlines, retries, and idempotency.
- Add parity tests proving that native gRPC and MCP reach the same application service and enforce equivalent permissions.
- Add performance benchmarks for latency, throughput, payload sizes, connection reuse, and streaming.
- Keep an in-process adapter test to ensure the direct integration path remains supported.
- Do not declare the integration complete based only on proto generation or a successful health check.

## 9. Implementation sequence

1. Inventory existing Andalus gRPC protobuf definitions, services, Framework contracts, and execution APIs.
2. Identify the smallest missing generic Andalus contracts and extend them upstream.
3. Implement a Numou AI native adapter against published Andalus contracts.
4. Implement one read-only end-to-end agent invocation against one Numou capability.
5. Add tenant, identity, authorization, trace, and audit propagation.
6. Add streaming and durable execution lifecycle where justified.
7. Expose selected Numou AI capabilities through MCP by delegating to the same application services.
8. Benchmark and test protocol parity before broad domain rollout.