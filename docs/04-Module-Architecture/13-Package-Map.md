# 04.13 HyperRaft Package Map

## Responsibility

Defines canonical ownership of Java packages and direct Gradle project
dependencies in the current local implementation. A dependency in this table is a
direct declared project edge, not a transitive classpath artifact. This reconciliation records existing declarations; it changes no dependency
or API and does not freeze the architecture.

## Package ownership

| Module | Root package |
| --- | --- |
| `hyperraft-tools` | `io.hyperraft.tools` |
| `hyperraft-core` | `io.hyperraft.core` |
| `hyperraft-discovery` | `io.hyperraft.discovery` |
| `hyperraft-consensus` | `io.hyperraft.consensus` |
| `hyperraft-replication` | `io.hyperraft.replication` |
| `hyperraft-storage` | `io.hyperraft.storage` |
| `hyperraft-transport` | `io.hyperraft.transport` |
| `hyperraft-transport-aeron` | `io.hyperraft.transport.aeron` |
| `hyperraft-runtime` | `io.hyperraft.runtime` |
| `hyperraft-client` | `io.hyperraft.client` |
| `hyperraft-server` | `io.hyperraft.server` |
| `hyperraft-observability` | `io.hyperraft.observability` |
| `hyperraft-control-plane` | `io.hyperraft.control` |
| `hyperraft-control-app` | `io.hyperraft.control.app` |
| `hyperraft-spring-boot-starter` | `io.hyperraft.spring.boot` |
| `hyperraft-integration-test` | `io.hyperraft.integration` (test only) |

## Direct project dependencies

| Module | Direct HyperRaft dependencies |
| --- | --- |
| `hyperraft-tools` | — |
| `hyperraft-core` | — |
| `hyperraft-discovery` | `hyperraft-core` |
| `hyperraft-consensus` | `hyperraft-core` |
| `hyperraft-storage` | `hyperraft-core`, `hyperraft-tools` |
| `hyperraft-transport` | `hyperraft-core`, `hyperraft-tools` |
| `hyperraft-observability` | `hyperraft-core`, `hyperraft-tools` |
| `hyperraft-replication` | `hyperraft-consensus`, `hyperraft-core`, `hyperraft-storage` |
| `hyperraft-transport-aeron` | `hyperraft-observability`, `hyperraft-transport` |
| `hyperraft-runtime` | `hyperraft-consensus`, `hyperraft-core`, `hyperraft-observability`, `hyperraft-replication`, `hyperraft-storage`, `hyperraft-tools`, `hyperraft-transport` |
| `hyperraft-client` | `hyperraft-core`, `hyperraft-discovery`, `hyperraft-tools`, `hyperraft-transport`, `hyperraft-transport-aeron` |
| `hyperraft-server` | `hyperraft-core`, `hyperraft-discovery`, `hyperraft-observability`, `hyperraft-runtime`, `hyperraft-storage`, `hyperraft-tools`, `hyperraft-transport`, `hyperraft-transport-aeron` |
| `hyperraft-control-plane` | `hyperraft-client`, `hyperraft-core`, `hyperraft-tools`, `hyperraft-transport` |
| `hyperraft-control-app` | `hyperraft-client`, `hyperraft-control-plane`, `hyperraft-discovery`, `hyperraft-transport-aeron` |
| `hyperraft-spring-boot-starter` | `hyperraft-discovery`, `hyperraft-server`, `hyperraft-transport-aeron`; test only: `hyperraft-client`, `hyperraft-transport` (fixtures) |
| `hyperraft-integration-test` | `hyperraft-client`, `hyperraft-control-app`, `hyperraft-control-plane`, `hyperraft-spring-boot-starter`, `hyperraft-tools`, `hyperraft-transport` (fixtures), `hyperraft-transport-aeron` (all test scope; Control App supplies the real launcher for process-crash acceptance) |

The opt-in `hyperraft-benchmark` module directly uses Tools, Client, Server, Observability, and
Transport-Aeron; it is outside the normal build. Its framework correctness tests and
Actions verification are covered by the separate
[continuous Benchmark task](../engineering/Benchmark-Platform.md).
The 2026-10-25 hosted quick Benchmark has run; formal capacity remains NOT RUN.
Benchmark-only Target/Client adapters now support the minimal SOFA JRaft Counter
smoke, with shared workload/measurement and native transport/storage boundaries.
The task and production architecture closeout
do not authorize performance runs.
The independent `hyperraft-mgt` frontend is not a Gradle module. It consumes
the versioned Control Admin API through its proxy; no Java module depends on
that frontend.

Codec configuration adds no production project edge. Starter uses SnakeYAML 2.2
at runtime for Spring Boot YAML input, confined to that adapter. Starter tests
also depend on Client and Transport test fixtures; Integration tests use the
same generated application fixtures. Fixture schemas/providers never enter the
production Transport artifact.

Core is JDK-only. Consensus, Storage, Transport, and Replication do not depend
on SBE generated business types. Transport's optional `codec.sbe` adapter API
depends on Agrona 2.5.0; SBE 1.39.0 is a build-time fixture generator. These
external dependencies do not add a HyperRaft module edge. The same modules do not depend
on Observability; Runtime and adapters bind observation at their actual
owners. Control Plane has no Runtime-internal dependency. The directed Gradle
graph must remain acyclic. Packages must not use a generic dumping-ground
`common`, `misc`, `helper`, `utils`, `manager`, `impl`, or `dto` root without an
explicit ownership reason.

## Proposed native catalog, topology and DR package placement — R3 IN_REVIEW

For the [lifecycle proposal](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md)
only; current dependency tables remain unchanged. The external catalog-etcd
module proposal is withdrawn. No new Gradle module is required by this design.

| Proposed package owner | Dependencies and boundary |
| --- | --- |
| Core identity/catalog/replication values | JDK-only types and invariants; no Client/HTTP/storage SDK |
| Core topology/protection values | Immutable physical location and protection policy/assessment invariants; no deployment SDK or runtime mutation |
| Control placement/topology assessment | Versioned inventory inputs and whole-plan protection assessment; no direct quorum, term or commit mutation |
| Server system catalog StateMachine/assembly | Existing Core, Runtime, Storage and Transport dependencies; catalog seed is explicit and does not ask its own catalog for permission |
| Control plan/bootstrap/switchover | Existing Client/Core/Tools boundary; uses typed commands, never a Server/Runtime implementation |
| Runtime write-authority/import/export | Existing Core/Consensus/Storage/Transport; local protocol/state owners; no Control or Client dependency |
| Transport catalog and stream adapters | Existing Core/Tools, byte codecs and bounded request correlation; no Runtime/Server/Client imports |
| Client catalog/routing adapter | Existing Core/Transport; accesses authority Group, keeps bounded route cache |
| Server catalog verification adapter | Existing Core/Transport; separate validation worker, no Server→Client edge |
| Storage instance/gate/cursor/pin owners | Existing Core/Tools; durable formats separate from network authorization |
| Integration tests | Existing test composition plus isolated native metadata Group and two business Clusters; no etcd fixture |

No per-Group pool or extra execution framework is implied. Exact wire and
persistent versions remain a reviewed prerequisite before implementation.
The implemented subset comprises `io.hyperraft.core.topology` for location
and coverage, `io.hyperraft.control.placement` for inventory and selection,
and `io.hyperraft.control.rebalance` for safe voter pairing. The remaining
catalog and DR entries are proposals. Existing Consensus owners retain
quorum/election state; a future synchronous predicate or cross-instance
visibility boundary must be reviewed in its owning contract before coding.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.13 HyperRaft Package Map

## Responsibility

Defines the canonical Gradle module, Java package, and dependency mapping.

## Package Layout

```text
hyperraft-tools            -> io.hyperraft.tools
hyperraft-core             -> io.hyperraft.core
hyperraft-discovery        -> io.hyperraft.discovery
hyperraft-consensus        -> io.hyperraft.consensus
hyperraft-replication      -> io.hyperraft.replication
hyperraft-storage          -> io.hyperraft.storage
hyperraft-transport        -> io.hyperraft.transport
hyperraft-transport-aeron  -> io.hyperraft.transport.aeron
hyperraft-runtime          -> io.hyperraft.runtime
hyperraft-client           -> io.hyperraft.client
hyperraft-server           -> io.hyperraft.server
hyperraft-observability    -> io.hyperraft.observability
hyperraft-control-plane    -> io.hyperraft.control
hyperraft-control-app      -> io.hyperraft.control.app
hyperraft-spring-boot-starter -> io.hyperraft.spring.boot
```

## Boundary

Package ownership follows module ownership.

Do not create generic dumping packages such as:

```text
common
misc
helper
util
manager
impl
dto
```

unless there is a specific architectural reason.

## Dependencies

```text
hyperraft-tools

hyperraft-core
├── hyperraft-tools
└── JDK

hyperraft-discovery
├── hyperraft-core
└── hyperraft-tools

hyperraft-observability
├── hyperraft-core
└── hyperraft-tools

hyperraft-consensus
├── hyperraft-core
└── hyperraft-tools

hyperraft-storage
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability

hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-observability
└── Jackson (bounded Admin observation JSON adapter)

hyperraft-transport-aeron
├── hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-observability
└── Aeron

hyperraft-replication
├── hyperraft-core
├── hyperraft-consensus
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability

hyperraft-runtime
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-consensus
├── hyperraft-replication
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability

hyperraft-client
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-transport
└── hyperraft-tools

hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-runtime
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── hyperraft-tools

hyperraft-control-plane
├── hyperraft-client
├── hyperraft-core
├── hyperraft-transport
├── hyperraft-tools
└── Jackson (Admin HTTP boundary)

hyperraft-control-app
├── hyperraft-control-plane
├── hyperraft-client
├── hyperraft-discovery
├── hyperraft-transport-aeron
└── Jackson (deployment configuration)

hyperraft-spring-boot-starter
├── hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── Spring Boot / Micrometer
```

No circular Gradle-module dependency is allowed.

The independent `hyperraft-mgt` frontend is not a Gradle module. Its browser
bundle depends only on the versioned Control Admin API through a same-origin
proxy; no Java module depends on the frontend. See [18-MGT.md](18-MGT.md).

`hyperraft-discovery` owns only the `HyperRaftDiscovery`/`Registry` topology contract and continues to depend on Core/Tools only. `ClientRouter` and `ConnectionManager` are internal to `hyperraft-client`; the shared `Connection` contract belongs to `hyperraft-transport.connection`, and `RpcClient`, `RpcServer`, `ProtocolCodec`, and `PayloadCodec<T>` belong to `hyperraft-transport.rpc`. Payload codec implementations for Raft types are assembled above Transport in Runtime/Server, so the dependency map does not gain `hyperraft-transport -> hyperraft-consensus` or `hyperraft-transport -> hyperraft-replication`. Physical channels stay in the selected Transport implementation. RPC is a package boundary in `hyperraft-transport`, not another Gradle module. No Client or Transport dependency is added to Discovery, and Runtime/Server still resolve effective peer NodeIds without importing Client.

`hyperraft-storage` owns the fixed first-version `io.hyperraft.storage.config.StorageConfig` and segmented-file implementation. Server / Runtime assemble storage directly; no separate storage selection module participates in this dependency map.

Optional `Sink`, `RealTimeSink`, `AsyncSink`, and Delivery/Replay behavior belong to `io.hyperraft.runtime.sink`; `hyperraft-core` has no Sink package. The three Core topology IDs are String value objects, as defined by [Core Identity](../05-Code-Level-Design/02-Core/01-Identity.md).


## Current MVP implementation packages

These packages organize the implemented MVP, without enabling the later APIs above.
Public Java visibility at a package boundary is for module collaboration; application
entry points remain `HyperRaftClient`, `HyperRaftServer`, and `ReplicaRuntime`.

| Package | Responsibility and boundary |
| --- | --- |
| `io.hyperraft.tools.concurrent.mailbox` | `BatchMailboxFactory` constructs bounded caller-driven mailboxes. The Disruptor adapter stays here; Runtime supplies existing managed State workers. No domain scheduling or per-Group threads. |
| `io.hyperraft.client.routing` | `ClientRouter` selects targets; routing strategies and bounded Leader hints stay package-private. No request retry or connection ownership. |
| `io.hyperraft.client.request` | `ClientOperations` assembles and exposes bounded write/read execution; exchanges, deadlines, admission credits, and retry state stay package-private. |
| `io.hyperraft.client.channel` | `ClientChannel` and its Aeron adapter expose local send completion; Client session owns start/stop and its shared executor. |
| `io.hyperraft.runtime.replica.election` | `ReplicaElection` owns term, vote, role, round, and timeout transitions. Round and deadline implementations are package-private. It does not depend on Replica orchestration. |
| `io.hyperraft.runtime.replica.readindex` | `ReadIndexCoordinator` orchestrates term/quorum checks; `ReadIndexBatches` owns bounded batch lifecycle and `ReadIndexBatch` owns correlation. They do not execute application queries. |
| `io.hyperraft.runtime.recovery` | `ReplicaRecovery` validates one Group's persisted election/log state and replays only its committed prefix before protocol startup. `RecoveryResult` and `RecoveryFailure` are immutable result and typed failure boundaries. |
| `io.hyperraft.transport.codec.record` | `RecordPayloadCodec` is the entry point for record/value encoding. Schemas, encoding dialects, scalar strategies, and nullable decorators stay package-private. Wire envelopes remain in the existing codecs. |
| `io.hyperraft.server.rpc` | `ClientServiceFactory` assembles the optional client RPC subsystem; `ClientService` exposes lifecycle and views. Request routing, responses, and the concrete service remain package-private. |

Client root assembly/session depend on request, routing, and channel; request depends
on routing and channel. Neither routing nor channel depends back on request or root
implementation classes (public failure types remain at their original API paths).
Replica root orchestration depends on election and readindex, never the reverse.
Server root assembly depends on rpc; rpc depends on write/query and configuration,
never on root Server implementation classes. Tests for package-private behavior live
in the owning package. Existing storage `file`/`election`/`log`, replication
`leader`/`follower`, and Tools `binary`/`concurrent` boundaries remain cohesive units.

</details>
