# HyperRaft — Overall Domain Architecture

## Implementation boundary

This document includes the long-term product architecture. Current mainline
implements typed business write results, Aeron, local segmented storage and
Snapshots, Membership, Placement/Rebalance, Control/MGT, and Server-local
Observability. The Sink/Kafka paths, remote Snapshot archive, and generic
ConnectionManager/RpcClient routing diagram below remain future designs.
They are not implementation or phase-approval claims. Current APIs and direct
dependencies are owned by the [design index](../00-README.md) and
[Package Map](../04-Module-Architecture/13-Package-Map.md).

Future Region/AZ topology, per-Group protection and independent-Cluster DR are
owned by [Multi-AZ architecture](10-Multi-AZ-And-DR.md), R3 IN_REVIEW.
Cluster is a logical boundary, not a physical AZ. These capabilities are
deferred and do not change the current replica-count or consensus contracts.

## 1. Product Model

**HyperRaft is designed as an embeddable Java Multi-Group Raft framework for low-latency, stateful applications.**

The application defines business state and behavior. HyperRaft provides the runtime that replicates commands, drives their execution, preserves recoverability, and delivers Runtime output derived from applied Commands.

```text
Application Server = Application Business Implementation + HyperRaft Server Runtime
```

For example, an **Account Server** contains the application's accounts, balances, and account-handling rules alongside the embedded HyperRaft runtime. They run in the **same process**.

The **Client SDK** is a separate library embedded in callers and the control plane. It accesses the deployed application servers; it does not execute their authoritative business logic.

## 2. Overall Architecture

```mermaid
flowchart TB
    subgraph CALLER["Business Caller · Process"]
        APP["Gateway / Business Service"]
        CLIENT["HyperRaft Client SDK<br/>Business API · Transport SPI"]
        APP <-->|"In-process API"| CLIENT
    end

    OPS["Dashboard / CLI / Operations Automation"]

    subgraph CONTROL["Control Plane · Separate Process"]
        ADMIN["HTTP Admin API<br/>Authorization · Management · Operations"]
        CONTROL_CLIENT["HyperRaft Client SDK<br/>Control API · Transport SPI"]
        ADMIN <-->|"In-process API"| CONTROL_CLIENT
    end

    subgraph CLUSTER["Application Cluster · Example: Account Service"]
        subgraph SERVER["Account Server · One Node / Process"]
            BUSINESS["Application StateMachine<br/>Account State · Command Handling · Queries"]

            subgraph RUNTIME["HyperRaft Server Runtime · Embedded Framework"]
                WIRE["Server Communication Endpoint<br/>Transport SPI · Default: Aeron"]
                GROUP["Group Runtime<br/>Consensus · Replication<br/>Execution · Durability · Recovery"]
                REALTIME["Real-time Sink"]
                SINK_CLIENT["HyperRaft Client SDK<br/>Outbound Commands · Transport SPI"]
                ASYNC["Async Sink<br/>Kafka Adapter"]
                SNAPSHOT["Snapshot Management<br/>Capture · Store · Restore"]
                REGISTRY["Metrics Registry"]
                EXPORTER["Metrics Exporter"]

                WIRE <--> GROUP
                GROUP -->|"Recoverable Command output"| REALTIME
                GROUP -->|"Recoverable Command output"| ASYNC
                REALTIME --> SINK_CLIENT
                GROUP <-->|"Checkpoint / recovery"| SNAPSHOT
                GROUP -.->|"Record server metrics"| REGISTRY
                REGISTRY --> EXPORTER
            end

            GROUP <-->|"In-process execution / state access"| BUSINESS
        end

        PEERS["Other Account Servers<br/>Same Runtime + Business Implementation"]
        FILES["Node-local Storage<br/>Raft Log · Metadata · Snapshots"]
    end

    MATCH["Matching Cluster<br/>Independent HyperRaft-based Service"]
    KAFKA["Kafka<br/>Asynchronous Output Consumers"]
    S3["S3-compatible Object Storage<br/>Snapshot Archive / Recovery Source"]
    MONITOR["Prometheus / Metrics Collector"]

    OPS <-->|"HTTPS · Admin API"| ADMIN
    CLIENT <-->|"Transport SPI · Default: Aeron · Client Protocol"| WIRE
    CONTROL_CLIENT <-->|"Transport SPI · Default: Aeron · Authorized Control Requests"| WIRE
    WIRE <-->|"Transport SPI · Default: Aeron · Raft Peer Protocol"| PEERS

    SINK_CLIENT <-->|"Transport SPI · Default: Aeron · New Business Commands / Responses"| MATCH
    ASYNC -->|"Kafka Protocol"| KAFKA

    GROUP <-->|"File I/O · Log Persistence / Recovery"| FILES
    SNAPSHOT <-->|"File I/O · Save / Load"| FILES
    SNAPSHOT <-->|"S3 API · Archive / Restore"| S3

    MONITOR -->|"HTTP Scrape · /metrics"| EXPORTER
```

The diagram expands **one application-server process**. Other nodes follow the same composition and have their own local storage. Network codecs belong to the communicating endpoints; storage encoding remains internal to persistence.

Transport SPI is the architecture-level substitution boundary. Aeron is the
current implemented transport; this diagram does not claim another working adapter.

### Client discovery and routing

```mermaid
flowchart LR
    CP[Control Plane topology] --> D[HyperRaftDiscovery]
    D --> REG[Registry: Clusters, Nodes, Endpoints, providers]
    REG --> CLIENT[HyperRaftClient]
    OBS[Observed current Group state] --> ROUTER[ClientRouter: dynamic Group and Replica selection]
    CLIENT --> ROUTER
    CLIENT --> CM[ConnectionManager: cached Node connections]
    REG --> CM
    ROUTER --> CM
    CM --> T[TransportClient: connect to Endpoint]
    T --> CONN[Connection: send / receive byte arrays]
    CM --> RPC[RpcClient: encode / match response]
    RPC --> CONN
    CLIENT --> RPC
```

Registry is a topology snapshot and contains neither Group-local Replica roles nor live connections. `ClientRouter` owns dynamic Group assignment and request-specific target selection. `ConnectionManager` establishes and caches Node connections and their `RpcClient` instances before they become eligible for requests; `TransportClient` creates each connection, RPC handles Request/Response, and `Connection` moves complete encoded messages over its physical channel. A Group move changes Router state without making topology or connection state a second Membership authority.

## 3. Domain Responsibilities

| Domain | Responsibility | Boundary |
|---|---|---|
| **Application Business Implementation** | Defines business state, command-handling rules, queries, and business Command meaning. | Runs inside the application server; does not implement Raft or perform downstream delivery during state-machine execution. |
| **Client SDK** | Provides business and management APIs, routing, and request/response communication. | Embedded library, not a separately deployed gateway. |
| **Group Runtime** | Coordinates consensus, replication, committed execution, consistency-aware reads, durability, and recovery. | Owns distributed execution mechanics, not account or matching rules. |
| **Real-time Sink** | Delivers recoverable Runtime output to latency-sensitive services, such as matching. | Uses the destination's client adapter; the HyperRaft-based example uses Client SDK + Aeron. |
| **Async Sink** | Delivers recoverable Runtime output to asynchronous messaging systems. | Uses a destination adapter, such as a Kafka producer adapter. |
| **Snapshot Management** | Coordinates coherent state capture, snapshot persistence, and restoration. | Uses local files and configured S3-compatible storage; belongs to recovery, not Runtime output delivery. |
| **Metrics Export** | Records server metrics in a registry and exposes them through an exporter. | Prometheus or an external collector collects directly from the server. |
| **Control Plane** | Manages clusters, nodes, Groups, membership, leadership, and operational tasks. | Receives HTTP Admin API requests and accesses servers through the Client SDK over Aeron. |

## 4. Core Domain Model

| Concept | Meaning |
|---|---|
| **Cluster** | A fixed set of physical Nodes forming one Group placement and failure domain; a deployment may contain several Clusters. |
| **Node** | An application-server process hosting Group replicas. |
| **Group** | An independent command-ordering, replicated-state, and consensus boundary. |
| **Replica** | One Group's local instance on one node, including its business state and recovery data. |

A node may host replicas of multiple Groups. **Leader and Follower are per-Group replica roles, not permanent roles of an entire server.** Each replica hosts its own application state machine and state.


Independent application clusters, such as account and matching, communicate through new business commands. They do not share a state machine or automatically share a cross-Group transaction.

## 5. Architectural Boundaries

**Business delivery has two parallel paths.** Real-time Sink serves matching-style, low-latency integration. Async Sink serves Kafka-style asynchronous integration. Neither is a prerequisite for the other, and neither destination participates in the source Group's consensus quorum. “Real-time” does not mean that state-machine execution synchronously waits for downstream processing.

**Snapshot storage is a separate recovery path.** Local files hold each node's WAL, metadata, and local snapshots. S3-compatible storage provides a configured snapshot archive and recovery source. It is not a third Runtime-output sink and is not placed on the per-command quorum-commit path.

**Metrics are exported by the server.** Server subsystems record into the internal registry; the exporter makes those metrics available externally. The scrape arrow shows the collector's request; metric data returns in the response. A collector may subsequently forward the data to a monitoring backend. The control plane is not a mandatory metrics relay.

**Management is separate from business traffic.** Dashboard, CLI, and automation use the control plane's HTTP Admin API. The control plane embeds the same Client SDK family as business callers, but uses management capabilities and authorization. Ordinary business requests do not pass through it.

**The state machine is embedded, not remote.** HyperRaft drives application logic within the server process. An internal account operation is the execution of an already committed command—not a second client call or another round of consensus.
