# M0.4 — Technology and Dependency Architecture Audit

## 1. Status

This is a source-inspection report based on the current default branches of `andalus-ai/andalus` and `andalus-ai/numou-ai`. It is not a Maven build or dependency-resolution result. No POMs or Java source were changed in either repository.

## 2. Verified repository baseline

### Andalus root Maven project

Observed in `andalus/pom.xml`:

| Setting | Current value |
|---|---|
| Group ID | `tech.kayys.andalus` |
| Parent artifact | `andalus-parent` |
| Parent version | `0.0.1` |
| Packaging | `pom` |
| Compiler release | `25` |
| Quarkus BOM property | `4.0.2` |
| Artifact distribution | GitHub Packages at `maven.pkg.github.com/andalus-ai/andalus` |

The root reactor includes API modules (`andalus-api-grpc`, `andalus-api-rest`, `andalus-sdk`), a selected set of runtime modules, and feature modules for graph, guardrails, RAG, vector, providers and tools. Some modules are explicitly excluded/commented out.

The root build also depends on a separate Andalus Framework repository and bootstraps external AQLI, Gamelan and other dependencies in CI before the Maven build. A clean Numou AI build must not assume those artifacts are available from Maven Central or from a developer's local Maven repository.

### Runtime parent/version discrepancy

The root reactor's ordinary modules use parent version `0.0.1`. The separate `runtime/andalus-runtime/pom.xml` declares parent version `1.0.0-SNAPSHOT` and is not listed in the root `<modules>`.

This is a material release and consumption gap. Do not add `andalus-runtime` as a Numou AI dependency until its parent, artifact coordinates, publication, and compatibility are reconciled upstream.

### Andalus SDK dependency shape

The inspected `api/andalus-sdk/pom.xml` inherits from `andalus-parent:0.0.1` and depends on internal Andalus artifacts including:
- `andalus-spi`
- `andalus-core`
- `andalus-execution-api`
- `andalus-state-api`
- `andalus-aqli-sdk` at a separately configured snapshot version

This is not yet evidence of a minimal, stable, independently consumable Numou AI integration API. The SDK's transitive dependency closure and published availability must be tested before selecting it for the embedded adapter.

### gRPC module dependency shape

The inspected `api/andalus-api-grpc/pom.xml` depends on a broad set of Andalus runtime/framework artifacts, including orchestration, project, runtime-core, HITL, SPI, knowledge, memory and their runtime modules, in addition to Quarkus gRPC.

Treat this as a server/API module, not automatically as a lightweight client library. A remote Numou AI client should depend on generated public protobuf/gRPC contracts and a deliberately published client artifact, not the full server module.

### Numou AI repository

The current `numou-ai` default branch is documentation-only: no Maven `pom.xml`, Maven Wrapper, Java module structure or CI workflow was found in the repository tree inspected for this audit.

This is an opportunity to establish a clean independent build rather than inheriting upstream inconsistencies.

## 3. Recommended technology baseline

| Layer | Recommendation | Rationale |
|---|---|---|
| Java | 21 for contracts/core; 25 only for adapters that consume current Andalus artifacts | Existing Numou modules use Java 21, while inspected Andalus root targets 25; isolate the compatibility boundary rather than raising every Numou module |
| Quarkus | 4.0.2 for Quarkus-based adapters/app only | Matches the inspected Andalus root BOM |
| Maven | Maven Wrapper, pinned to a tested Maven 3.9.x release | Reproducible developer and CI builds |
| Contracts | Plain Java; no Quarkus dependency | Keeps DTOs and ports portable |
| Core | Plain Java; no transport/runtime implementation dependencies | Prevents runtime coupling |
| Domain packs | Plain Java by default; depend on public Numou APIs | Keep domain capabilities independently composable |
| Embedded adapter | Quarkus/CDI only if required by the verified public Andalus integration API | Avoid pulling Quarkus into contracts/core |
| gRPC adapter | Generated client stubs and gRPC client runtime only | Avoid server/runtime dependency closure |
| MCP adapter | Optional MCP SDK at the edge only | Keep protocol dependencies out of core |

Quarkus 4 requires Java 21 or newer; Java 25 is recommended by the Quarkus 4 release information. The Java 25 recommendation here is driven additionally by the inspected Andalus compiler target. If Andalus publishes a Java 21-compatible API line later, Numou AI can revisit its minimum runtime target.

Do not force Quarkus into every Numou AI module. Only deployable applications and adapters that actually use Quarkus should import the Quarkus platform BOM or depend on Quarkus extensions.

## 4. Proposed Numou AI Maven structure

Start with one independent Maven parent and a deliberately small reactor:

```text
numou-ai/
  pom.xml                         # independent parent and reactor
  contracts/
    pom.xml                       # plain Java public contracts
  core/
    pom.xml                       # application use cases and ports
  capability/
    pom.xml                       # manifest validation/registry abstractions
  adapters/
    andalus-embedded/
      pom.xml                     # optional; only after public API is verified
    andalus-grpc/
      pom.xml                     # optional remote client
    mcp/
      pom.xml                     # optional interoperability edge
  app/
    pom.xml                       # optional deployable composition root
```

This is a staged target, not an instruction to create every directory now. The first build should contain only `contracts` and `core`, with a small test module if needed. Add adapters only after their upstream contracts and artifact coordinates are verified.

Domain packs should be added when the first domain API has been inspected. Do not add empty Finance, Commerce, CRM, Workforce or Logistics artifacts just to reserve names.

## 5. Dependency policy

### Numou AI owns its parent and release version

- Use a Numou AI parent such as `tech.kayys.numou:numou-ai-parent` (provisional coordinate; confirm repository namespace conventions before implementation).
- Do not use `tech.kayys.andalus:andalus-parent` as a Maven parent.
- Do not align Numou AI's own release version to Andalus's parent version.
- Pin Andalus artifacts explicitly through one property or an internal dependency BOM after upstream artifacts have a coherent published version line.
- Do not use dynamic versions or unbounded snapshots in release builds.

### Dependency direction

```text
numou-ai-contracts
        ^
        |
numou-ai-core
   ^       ^       ^
   |       |       |
capability policy context
   ^
   |
domain packs / tool adapters

andalus embedded / gRPC / MCP adapters
        implement core ports

app composition root
        selects optional modules
```

- Contracts and core must not import Quarkus, gRPC, MCP SDKs, or Andalus implementation packages.
- No domain pack may depend on another domain pack's implementation or persistence.
- Adapter dependencies must be optional and isolated.
- The app module composes only the modules selected by the deployment.
- Avoid a single all-in-one Numou AI starter dependency that makes every domain pack mandatory.

### Repository and artifact resolution

Andalus currently configures GitHub Packages distribution. Before adding private/upstream artifacts:
1. Confirm the exact published group/artifact/version coordinates.
2. Confirm release and snapshot publication status.
3. Configure CI credentials through GitHub Actions secrets/environment, never committed Maven settings.
4. Test resolution in a clean Maven repository.
5. Verify the complete transitive dependency closure.
6. Ensure a released Numou AI build does not require sibling checkouts or developer-local artifacts.

## 6. Required upstream Andalus alignment

These should be tracked as upstream work in the Andalus repository, not silently patched from Numou AI:

| Priority | Gap | Required outcome |
|---|---|---|
| P0 | Parent/version split: root `0.0.1` vs excluded runtime parent `1.0.0-SNAPSHOT` | One documented and reproducible release/version strategy |
| P0 | Public SDK artifact closure and publication unclear | Minimal published embedded execution API with supported lifecycle/factory and documented dependency closure |
| P0 | gRPC server module is broad and server-oriented | Separate generated public client contract/artifact and documented service compatibility |
| P1 | Framework and external bootstrap dependencies | Publish/version the required Framework API closure or provide a reproducible dependency BOM and CI setup |
| P1 | Commented/excluded modules and reactor inventory | Publish an authoritative module/artifact catalog with support status |
| P1 | Snapshot dependency usage | Release-compatible dependency policy and CI checks against accidental snapshots |
| P2 | Compatibility metadata | Publish Java, Quarkus, API and runtime compatibility matrix |

The dedicated agent-run gRPC data-plane contract remains an upstream requirement if the current public APIs do not provide durable submit/get/events/cancel semantics. Operator admin RPCs must not be substituted for application agent invocation.

## 7. Numou AI implementation gates

Before creating the first POM:
- [ ] Confirm the desired Maven group ID and artifact naming convention.
- [ ] Confirm the repository's Java 25 toolchain availability in CI and developer environments.
- [ ] Decide whether Quarkus belongs only in adapter/app modules (recommended).
- [ ] Choose a tested Maven Wrapper version.
- [ ] Confirm Andalus artifact versions and clean-repository resolution.
- [ ] Confirm public SDK API lifecycle and supported embedded execution semantics.
- [ ] Confirm generated gRPC client artifact availability separately from the server.
- [ ] Add CI that builds contracts/core without Andalus, Quarkus or MCP dependencies.

Before implementing the embedded adapter:
- [ ] Compile against published public SDK/SPI artifacts, not local sibling sources.
- [ ] Add contract tests for execution lifecycle, identity propagation, cancellation and error mapping.
- [ ] Verify the adapter does not instantiate or own a second runtime.

Before implementing the remote adapter:
- [ ] Use a supported public client contract.
- [ ] Test authentication, delegated subject and tenant validation.
- [ ] Test durable event cursor replay, cancellation and idempotent submission.

## 8. Audit limitations

- No Maven build, dependency tree, package publication or clean-room resolution was executed.
- POM inspection establishes declared dependencies, not successful artifact availability.
- Current branch content may change; re-run the inventory before implementing adapters.
- The recommended Numou AI group ID is provisional and requires confirmation against the Andalus/Numou namespace policy.

## 9. Recommended next action

Resolve the Andalus P0 release/API gaps first, while starting Numou AI's independent `contracts` and `core` Maven foundation only after confirming the group ID and Java 25 CI toolchain. Keep the first implementation free of Andalus runtime dependencies so the core can compile and test independently.


## 10. M0.5 implementation update

The repository now has an independent Maven reactor:
- `tech.kayys.numou:numou-ai-parent:0.1.0-SNAPSHOT`
- `numou-ai-contracts`
- `numou-ai-core`

The parent defaults to Java 21. The contracts module currently provides `ExecutionId`, `ExecutionStatus`, and a validated `RequestContext`. Core provides an initial `AgentExecutionPort` and a small unit test. CI uses Temurin Java 21 and runs `mvn clean verify`.

This does not establish compatibility with Andalus yet: no Andalus artifact is a dependency of these modules. The optional adapter baseline remains Java 25 until upstream publishes a compatible lower-bytecode API line.

The Maven Wrapper is not yet present. CI currently relies on the Maven installation on the GitHub-hosted runner; pin and verify a Maven Wrapper distribution before treating local and CI Maven versions as fully reproducible.
