# HyperRaft

An embeddable Java framework for applications built on multiple independent Raft groups.

HyperRaft runs alongside your application's state machine in the same process.
Your application defines commands, queries, and business state; HyperRaft handles
consensus, replication, committed execution, persistence, and recovery. A separate
client library routes requests to the application cluster over Aeron.

**Development status:** `0.1.0-SNAPSHOT`. The implementation and APIs are evolving.
The design documents also describe capabilities beyond the current implementation;
see the [test gates](docs/testing/README.md) and
[observability acceptance status](docs/observability/07-Acceptance-Status.md) for
recorded evidence and remaining gaps.

## Capabilities

- **Multiple Raft groups per node:** independent leadership, membership, logs, and
  application state for each group.
- **Replicated state machines:** typed commands and queries, ordered committed
  execution, and asynchronous client operations.
- **Consistency-aware reads:** linearizable reads through ReadIndex and an explicit
  local-read mode.
- **Persistence and recovery:** segmented file logs, persisted Raft metadata,
  snapshots, restart recovery, and snapshot-based catch-up.
- **Membership and operations:** learner-based membership changes, leadership
  transfer, rebalance, and node drain through the management path.
- **Bounded execution:** shared managed workers, bounded mailboxes, and explicit
  admission and backpressure policies.
- **Optional observability:** node-local Prometheus export, diagnostics, health
  views, alerting rules, and Grafana dashboards.
- **Application integration:** a Java server runtime, client SDK, and Spring Boot
  starter, with an optional standalone control plane and web console.

## Architecture

```mermaid
flowchart LR
    Caller[Business application] --> Client[HyperRaft client SDK]
    Client -->|Aeron| Server
    subgraph Node[Application server process]
        Server[HyperRaft server runtime] <--> State[Application state machines]
        Server <--> Storage[Local logs, metadata, and snapshots]
    end
    Server <-->|Aeron| Peers[Peer application servers]
    Console[Operator console] -->|HTTPS| Control[Control plane]
    Control -->|Client SDK / Aeron| Server
    Prometheus[Prometheus] -->|HTTP scrape| Server
```

A **node** hosts local **replicas** of one or more **groups**. Each group is an
independent consensus and command-ordering boundary. Leader and follower roles
belong to a group's replicas, rather than to an entire node. Applications must not
assume a shared transaction across groups.

Business requests go directly through the client SDK to application servers. The
control plane handles administrative operations and has its own lifecycle.
Core domain types remain independent of Aeron, Spring, and storage implementations.

See the [system architecture](docs/01-System-Architecture/01-Domain-Architecture.md)
and [module boundaries](docs/04-Module-Architecture/00-README.md) for the full design.

## Getting started

### Requirements

- **JDK 21**, with `JAVA_HOME` pointing to the installation.
- The included **Gradle wrapper**; a separate Gradle installation is unnecessary.
- Access to dependency repositories for the first build. Use `--offline` only after
  the Gradle distribution and dependencies have been cached.
- **Node.js 22 or newer and pnpm** only when working on the web console.

### Build and test

```sh
git clone https://github.com/smartscity/HyperRaft.git
cd HyperRaft
./gradlew clean build
```

On Windows, use `gradlew.bat` in place of `./gradlew`.

The build runs Java unit tests and integration tests. Integration acceptance uses
real Aeron transport and requires local networking and writable temporary storage.
The web console has a separate build. Benchmarks are excluded from the default
Gradle project set and are not part of the current development phase.

To run the test tiers separately:

```sh
# Unit tests and the fast module boundary check
./gradlew test -x :hyperraft-integration-test:test

# Integration acceptance, including real Aeron and fault scenarios
./gradlew :hyperraft-integration-test:test

# A focused, three-node multi-group example
./gradlew :hyperraft-integration-test:test \
  --tests 'io.hyperraft.integration.MultiGroupIntegrationTest.threeNodesElectOneLeaderPerGroup'
```

The focused test creates a temporary cluster and checks that both groups elect a
leader. It is a useful starting point for exploring server assembly and group
isolation. The [test architecture](docs/testing/README.md) explains acceptance
coverage, fault injection, and the distinction between active and future gates.

## Integrating an application

1. Define application commands and queries using the contracts in
   `hyperraft-core`, and implement a deterministic `StateMachine`.
2. Provide a separate state machine for each hosted group. Keep network calls and
   other external side effects out of committed state-machine execution.
3. Assemble `HyperRaftServer` with node identity, group membership, peer transport,
   local storage, and the application's state machines and codecs.
4. Use `HyperRaftClient` to execute commands and issue queries for a `GroupId`.
   Queries default to `LINEARIZABLE`; choose `LOCAL` explicitly when stale local
   state is acceptable.
5. Own startup and shutdown at the application boundary so accepted work and
   resources follow the runtime's lifecycle contracts.

The repository contains executable integration examples:

| Example | What to explore |
| --- | --- |
| [Typed writes](hyperraft-integration-test/src/test/java/io/hyperraft/integration/TypedWriteIntegrationTest.java) | Commands, codecs, client writes, and committed application state |
| [Queries](hyperraft-integration-test/src/test/java/io/hyperraft/integration/QueryIntegrationTest.java) | Linearizable and local reads |
| [Multiple groups](hyperraft-integration-test/src/test/java/io/hyperraft/integration/MultiGroupIntegrationTest.java) | Independent elections and state on shared nodes |
| [Spring Boot](hyperraft-spring-boot-starter/src/test/java/io/hyperraft/spring/boot/HyperRaftStarterSmokeTest.java) | Property binding, application beans, and lifecycle management |

Start with the [configuration guide](docs/03-Configuration/00-README.md) for design
context and the examples above for the current API. For Spring Boot, provide a
`StateMachine` bean for a single group or a `StateMachineFactory` for multiple
groups; the starter assembles and manages the server lifecycle.

## Repository layout

| Module / directory | Responsibility |
| --- | --- |
| `hyperraft-core` | Domain contracts, identities, commands, queries, membership, and state machines |
| `hyperraft-tools` | Binary utilities, managed executors, and bounded mailbox adapters |
| `hyperraft-consensus` | Elections, leadership, commit rules, membership, and read coordination |
| `hyperraft-replication` | Leader and follower replication, progress, and catch-up |
| `hyperraft-storage` | Durable logs, metadata, snapshots, and recovery storage |
| `hyperraft-transport` | Transport contracts, codecs, peer messages, and RPC |
| `hyperraft-transport-aeron` | Aeron transport implementation |
| `hyperraft-discovery` | Cluster and node topology contracts and registry |
| `hyperraft-runtime` | Group and replica orchestration, apply execution, reads, and recovery |
| `hyperraft-server` | Embedded server assembly, request handling, and lifecycle |
| `hyperraft-client` | Asynchronous client APIs, routing, and bounded request exchanges |
| `hyperraft-observability` | Typed metrics, diagnostics, health, and export |
| `hyperraft-control-plane` | Administrative APIs, authorization, and operation orchestration |
| `hyperraft-control-app` | Standalone control-plane launcher and deployment assembly |
| `hyperraft-spring-boot-starter` | Spring Boot configuration and lifecycle integration |
| `hyperraft-integration-test` | Cluster acceptance tests and fault scenarios |
| `hyperraft-mgt` | Independent React / Ant Design operator console |
| `deploy` | Prometheus configuration, rules, and Grafana dashboards |
| `docs` | Architecture, configuration, detailed design, flows, and acceptance records |

The [package map](docs/04-Module-Architecture/13-Package-Map.md) owns dependency
direction. The `hyperraft-benchmark` directory is reserved for separately scoped
benchmark work; do not run benchmarks in the current phase.

## Operations and observability

The optional [control application](docs/04-Module-Architecture/17-Control-App.md)
exposes the management API from a separate process. Its
[deployment configuration](docs/03-Configuration/10-Control-Plane.md) covers
topology, TLS, credentials, and local operation metadata. The
[web console guide](hyperraft-mgt/README.md) describes frontend development and
deployment. The console uses a same-origin proxy and deployment credentials, and
is intended for a trusted operator network; it has no user login of its own.

Standalone server observation is opt-in. When enabled, a bounded listener exposes
`/metrics`, `/health`, and `/diagnostics`; programmatic diagnostics are also
available with the listener disabled. Follow the
[observability guide](docs/observability/00-README.md) for enablement, the
[Prometheus example](deploy/prometheus/prometheus.yml.example) for scraping and
rules, and the [Grafana guide](deploy/grafana/README.md) for dashboard setup.

Metrics have bounded identities and cardinality. Some catalog entries are still
reserved without production emitters, and no sink delivery runtime is active in
the current phase. Consult the
[acceptance gaps](docs/observability/07-Acceptance-Status.md) before interpreting
an absent time series as zero activity.

## Documentation and contributing

| Topic | Entry point |
| --- | --- |
| Domain model | [Core domain model](docs/02-Domain-Model/02-HyperRaft-Core-Domain-Model.md) |
| Raft protocol | [Protocol design](docs/01-System-Architecture/09-Raft-Protocol.md) |
| Configuration | [Configuration index](docs/03-Configuration/00-README.md) |
| Module ownership | [Module architecture](docs/04-Module-Architecture/00-README.md) |
| Runtime interactions | [Core flows](docs/06-Core-Flows/00-README.md) |
| Testing | [Test architecture and gates](docs/testing/README.md) |
| Metrics and runbooks | [Observability](docs/observability/00-README.md) |

Before changing production code or tests, read [AGENTS.md](AGENTS.md), the
[Architecture & Coding Constitution](docs/engineering/HyperRaft%20Architecture%20%26%20Coding%20Constitution.md),
and the [Design Pattern First Policy](docs/engineering/HyperRaft%20Design%20Pattern%20First%20Policy.md),
then the owning design and current phase requirements. Changes should keep state
with its owner, preserve module boundaries, bound resource usage, and include the
applicable tests and architecture review. Report checks actually executed and
keep documented future capabilities separate from implemented behavior.
