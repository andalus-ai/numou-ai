# M0.7 — Capability Invocation and Authorization Boundary

## Purpose

M0.7 adds a narrow application service that resolves an enabled capability operation, obtains a current authorization decision, verifies required approval, and dispatches to the owning Numou domain adapter.

It does not implement authentication, Numou Security policy, an approval workflow, input-schema validation, or domain transactions.

## Invocation flow

1. A trusted transport adapter authenticates the caller and resolves the tenant.
2. The adapter constructs a validated `RequestContext`; it must not accept identity/tenant/permission claims from prompts or tool arguments.
3. The invocation service validates the presence of context and resolves the enabled capability and operation.
4. The authorization port asks Numou Security/domain policy for a current decision.
5. For HIGH/CRITICAL EXECUTE operations, the approval port verifies an authoritative approval record.
6. The operation is dispatched through the matching READ, PROPOSE, or EXECUTE method.
7. The owning domain API validates its business invariants and owns the transaction.

## Ports

| Port | Owner / responsibility |
|---|---|
| `CapabilityRegistry` | Deployment composition and enabled capability resolution |
| `CapabilityAuthorizationPort` | Adapter to Numou Security and domain authorization |
| `CapabilityApprovalPort` | Adapter to the authoritative approval owner |
| `CapabilityOperationPort` | Typed domain operation adapter |

The core service depends only on these ports and contracts. Adapters are supplied by the deployment composition root.

## Fail-closed behavior

- Missing request context: `UNAUTHENTICATED_CONTEXT`.
- Disabled/unavailable capability: `CAPABILITY_UNAVAILABLE`.
- Missing operation: `OPERATION_NOT_FOUND`.
- Denied or indeterminate authorization: invocation is blocked.
- Authorization provider failure: `AUTHORIZATION_UNAVAILABLE`.
- Pending or missing approval: `APPROVAL_REQUIRED`.
- Rejected approval: `APPROVAL_REJECTED`.
- Approval provider failure: `APPROVAL_UNAVAILABLE`.

No domain handler is called until authorization succeeds and any required approval is confirmed. Safe error messages do not expose policy internals.

## Effect semantics

- `READ` dispatches only to `CapabilityOperationPort.read`.
- `PROPOSE` dispatches only to `CapabilityOperationPort.propose`. The adapter must create a non-committing proposal/preview.
- `EXECUTE` dispatches only to `CapabilityOperationPort.execute`. The domain service must revalidate authorization and business invariants at the point of mutation and own the transaction.

Distinct methods make the intended effect explicit but cannot technically prove that an adapter's implementation is side-effect-free. Domain adapter contract tests must verify READ and PROPOSE semantics.

## Trust and tenancy boundary

`RequestContext` is a transport-neutral value object, not a cryptographic credential. Its constructor validation does not prove that the values came from a trusted identity provider. Only trusted ingress adapters may construct it from authenticated identity and authoritative tenant resolution. Production authorization adapters must reject missing, stale, mismatched, or unverifiable context.

The current minimal context has a required tenant ID and optional delegated subject. Whether a delegated subject is mandatory is a policy of the specific operation and must be enforced by the authorization adapter. No role or permission list is copied into the context.

The registry and invocation service do not grant access. Authorization must be evaluated for every call using the authenticated service principal, delegated subject (when present), tenant, resource scope, action, and current policy.

## Approval boundary

The invocation service checks approval only for HIGH/CRITICAL EXECUTE descriptors. The approval adapter must validate that the approval is genuine, current, scoped to the correct tenant and operation/resource, issued by an authorized approver, and bound to the request or its immutable business intent. A prompt, chat statement, model output, or arbitrary request attribute is not an approval.

The service does not create, update, or infer approval records. PENDING, REJECTED, NOT_FOUND, and provider failure all prevent execution.

## Known limitations / next hardening

- The core currently accepts bounded JSON strings; schema validation and typed payload binding must be provided before a production adapter invokes a domain operation.
- Idempotency is not yet enforced by this service. Mutating adapters/domain APIs must enforce idempotency atomically; a future application port should formalize this contract.
- Authorization and approval adapter contract tests against real Numou Security/approval APIs remain outstanding.
- The current invocation API has no resource reference field. Resource-level authorization must be derived from validated operation input by the owning domain adapter or introduced as a typed invocation scope before broad production use.
- READ/PROPOSE purity depends on adapter behavior and needs contract tests.
- No Andalus adapter, HTTP/gRPC endpoint, MCP tool, or business-domain adapter is implemented by this milestone.

## Acceptance tests included

The core unit tests verify authorization denial before dispatch, approval pending before high-risk execution, approved high-risk execution, distinct READ/PROPOSE dispatch, missing context rejection, and approval-provider failure before dispatch. They use in-memory ports and do not substitute for integration tests against live Numou services.
