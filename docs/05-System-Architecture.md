# HyperRaft System Architecture

This document is the Source of Truth for top-level deployment architecture, Data Plane / Control Plane boundaries, module relationships, and communication protocols.

Detailed Control Plane design is owned by `control-plane/01-Control-Plane-Design.md`.

Detailed end-to-end execution flows are owned by `flows/`.

## 1. Deployment Architecture

HyperRaft has two distinct usage roles:

- **Business Data Plane** — business applications submit Commands and Queries.
- **Control Plane** — operators manage Cluster, Node, Group, Membership, Leadership, Release, Routing, Snapshot, Diagnostics, and Observability.

Both use the same `hyperraft-client` SDK and transport infrastructure.

Control capabilities require an authorized management identity.

```mermaid
flowchart LR
    subgraph BIZ["Business Data Plane"]
        APP["Gateway Application"]
        BC["hyperraft-client<br/>SDK"]
        APP -->|"Java API<br/>submit / query"| BC
    end

    subgraph CTRL["HyperRaft Control Plane"]
        DASH["Dashboard"]
        CLI["HyperRaft CLI"]
        ADMIN["Admin API<br/>Spring MVC"]
        CS["Control Service"]
        CC["hyperraft-client<br/>SDK"]

        DASH -->|"HTTPS / REST"| ADMIN
        CLI -->|"HTTPS / REST"| ADMIN
        ADMIN -->|"Java API"| CS
        CS -->|"Authorized Control API"| CC
    end

    subgraph CL["HyperRaft Cluster<br/>Each Group has 3 or 5 voting Replicas"]
        A["Node A<br/>Group1 Leader<br/>Group2 Follower"]
        B["Node B<br/>Group1 Follower<br/>Group2 Leader"]
        C["Node C<br/>Group1 Follower<br/>Group2 Follower"]

        RTS["Real-time Sink<br/>in-process"]
    end

    subgraph PUB["Async Publish Layer<br/>Non-voting"]
        L1["Learner<br/>Follow + Replay + Publish"]
        L2["Standby Learner<br/>Follow only"]
        AS["Async Sink"]
    end

    RT["Matching / Pricing / Risk"]
    K["Kafka"]
    OBJ["Object Storage<br/>Snapshot / Archived Log"]
    DS["Downstream<br/>WebSocket / Clearing / Risk / Warehouse"]

    BC -->|"Aeron UDP<br/>Client Protocol"| A
    BC -->|"Aeron UDP<br/>Client Protocol"| B
    BC -->|"Aeron UDP<br/>Client Protocol"| C

    CC -->|"Aeron UDP<br/>Client Protocol<br/>Authorized Control Request"| A
    CC -->|"Aeron UDP<br/>Client Protocol<br/>Authorized Control Request"| B
    CC -->|"Aeron UDP<br/>Client Protocol<br/>Authorized Control Request"| C

    A <-->|"Aeron UDP<br/>Raft Peer Protocol"| B
    A <-->|"Aeron UDP<br/>Raft Peer Protocol"| C
    B <-->|"Aeron UDP<br/>Raft Peer Protocol"| C

    A -->|"Synchronous Result"| RTS
    RTS -->|"Real-time"| RT

    A -->|"Aeron UDP<br/>Log Replication<br/>Learner excluded from quorum"| L1
    A -->|"Aeron UDP<br/>Log Replication"| L2

    L1 -->|"Event + Cursor"| AS
    AS -->|"Kafka Producer Protocol"| K
    K --> DS

    A -.->|"S3-compatible API<br/>Snapshot / Archive"| OBJ
    L1 -.->|"S3-compatible API<br/>Recovery / Archive"| OBJ
```

`hyperraft-client` is an SDK/library, not a standalone service.

Business Gateway and `hyperraft-control` embed the same SDK but use different API capabilities and identities.

## 2. Client Architecture

HyperRaft exposes one Client SDK with two API surfaces.

```mermaid
flowchart TB
    SDK["hyperraft-client SDK"]

    BIZ["Business API<br/>submit(Command)<br/>query(Query)"]
    CTRL["Control API<br/>Leadership / Membership<br/>Snapshot / Release / Inspect"]

    AUTH["Authorization<br/>Principal → Role → Permission"]

    CORE["Client Core<br/>Routing / Discovery<br/>Transport / Timeout / Retry"]

    SDK --> BIZ
    SDK --> CTRL

    BIZ --> CORE
    CTRL --> AUTH
    AUTH --> CORE
```

### Business API

Business API is intentionally narrow:

```text
submit(Command)
query(Query)
```

Normal business applications do not receive management permissions.

### Control API

Control API provides HyperRaft management capabilities such as:

- transfer leadership;
- add/remove voter;
- add/promote/remove Learner;
- trigger Snapshot;
- inspect Cluster / Node / Group;
- routing management;
- release management;
- diagnostics.

Control API access requires authorization.

### Authorization

Management authority is not determined by which SDK artifact is used.

It is determined by the authenticated identity and granted permissions.

```text
Request
→ Authentication
→ Principal
→ Role
→ Permission
→ Authorization
→ Operation
```

Roles group permissions.

Permissions authorize concrete operations.

The exact authentication mechanism and permission catalog are owned by the Control Plane security design.

## 3. Data Plane

The Data Plane describes logical execution.

Thread ownership belongs to `thread-model/00-README.md`.

```mermaid
flowchart LR
    CLIENT["hyperraft-client<br/>Business API"] -->|"Aeron UDP<br/>Client Protocol"| HR["HyperRaft Cluster"]

    HR --> LOG["Log / LogEntry"]
    LOG --> COMMIT["Commit"]
    COMMIT --> SM["StateMachine"]

    MS["ManagedState"] -->|"state()"| STATE["Application State"]

    SM -->|"apply(State, Command)"| STATE
    SM -->|"query(State, Query)"| STATE

    MS -->|"capture()"| SNAP["Snapshot"]
    SNAP -->|"persist"| STORE["Storage"]

    SM -->|"emit"| SINK["Sink"]

    SINK --> RTS["Real-time Sink"]
    SINK --> AS["Async Sink"]

    RTS --> REALTIME["Matching / Pricing / Risk"]
    AS --> ASYNC["Kafka / WebSocket / Downstream"]
```

### State Execution

```text
Committed Command
→ StateMachine.apply(State, Command)
→ Application State
```

`StateMachine` owns application behavior.

`ManagedState` owns application State lifecycle.

`ManagedState.state()` provides the State used by StateMachine.

### Query

```text
Query
→ read safety
→ StateMachine.query(State, Query)
→ Response
```

Read-safety details are owned by `09-Raft-Protocol.md`.

### Snapshot

```text
ManagedState
→ capture()
→ Snapshot
→ Storage
```

Snapshot is a ManagedState lifecycle capability.

### Sink

Sink consumes results produced by application execution.

```text
Sink
├── Real-time Sink
│   ├── Matching
│   ├── Pricing
│   └── Risk
│
└── Async Sink
    ├── Kafka
    ├── WebSocket
    └── Custom Downstream
```

Real-time Sink executes synchronously with the real-time application path.

Async Sink decouples downstream publishing from the synchronous application path.

`emit` in the diagram describes a logical relationship only. It does not freeze a `StateMachine.emit()` Java method.

If Matching determines or mutates authoritative application State, Matching remains part of StateMachine behavior rather than a Sink.

Matching belongs to Real-time Sink only when it consumes an already-determined application result.

## 4. Control Plane

`hyperraft-control` is the HyperRaft management product.

It provides Dashboard, Admin API, CLI backend, and operational workflows.

```mermaid
flowchart LR
    DASH["Dashboard"]
    CLI["HyperRaft CLI"]

    subgraph CP["hyperraft-control Process"]
        ADMIN["Admin API<br/>Spring MVC"]
        SERVICE["Control Service"]
        CLIENT["hyperraft-client<br/>Control API"]
        AUTH["Authorization"]

        ADMIN -->|"Java API"| SERVICE
        SERVICE --> AUTH
        AUTH -->|"Authorized Operation"| CLIENT
    end

    subgraph CL["HyperRaft Cluster"]
        A["Node A"]
        B["Node B"]
        C["Node C"]
    end

    DASH -->|"HTTPS / REST"| ADMIN
    CLI -->|"HTTPS / REST"| ADMIN

    CLIENT -->|"Aeron UDP<br/>Client Protocol"| A
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| B
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| C
```

Control Plane capabilities include:

| Capability | Examples |
|---|---|
| Dashboard | Cluster / Node / Group status |
| Cluster Management | Cluster inspection and configuration |
| Node Management | inspect / drain / operational actions |
| Group Management | create / inspect / lifecycle |
| Membership | voter / learner changes |
| Leadership | transfer leadership |
| Release Management | version / rollout / desired release state |
| Routing Management | routing version / topology |
| Snapshot Management | trigger / inspect |
| Diagnostics | runtime / storage / recovery inspection |
| Observability | metrics and health views |

Control Plane does not depend on HyperRaft Runtime internals.

## 5. Module Architecture

All modules belong to the HyperRaft repository unless explicitly separated later.

`hyperraft-client` is one SDK/library with Business API and Control API capability boundaries.

```mermaid
flowchart TB
    subgraph REPO["HyperRaft Repository"]
        API["hyperraft-api"]
        CLIENT["hyperraft-client<br/>SDK"]
        CORE["hyperraft-core"]
        RT["hyperraft-runtime"]
        CODEC["hyperraft-codec"]
        STORAGE["hyperraft-storage"]
        TRANSPORT["hyperraft-transport"]
        CONTROL["hyperraft-control"]
        OBS["hyperraft-observability"]
        SINK_SPI["hyperraft-sink-spi"]
        SINK_ADAPTER["hyperraft-sink-adapters"]
    end

    CONTROL -->|"embed / Java API<br/>Control API"| CLIENT

    CLIENT --> API
    CLIENT --> TRANSPORT

    RT --> CORE
    RT --> CODEC
    RT --> STORAGE
    RT --> TRANSPORT
    RT --> OBS
    RT --> SINK_SPI

    STORAGE --> CODEC
    TRANSPORT --> CODEC

    SINK_ADAPTER --> SINK_SPI
```

## 6. Module Responsibilities

| Module | Responsibility |
|---|---|
| `hyperraft-api` | Stable public contracts shared across Client/Runtime boundaries |
| `hyperraft-client` | Official SDK: Business API, authorized Control API, routing, discovery, transport, timeout/retry |
| `hyperraft-core` | Pure Raft domain semantics and protocol algorithms |
| `hyperraft-runtime` | Agent execution and Group/Replica runtime coordination |
| `hyperraft-codec` | Wire/storage physical encoding |
| `hyperraft-storage` | Log/Snapshot physical persistence |
| `hyperraft-transport` | Client/peer network transport |
| `hyperraft-control` | Dashboard, Admin API, management workflows, release/cluster operations |
| `hyperraft-observability` | Metrics registry/export integration |
| `hyperraft-sink-spi` | Stable application-result Sink contract |
| `hyperraft-sink-adapters` | Kafka and custom Sink implementations |

## 7. Communication Protocols

| From | To | Protocol |
|---|---|---|
| Dashboard | `hyperraft-control` | HTTPS / REST |
| HyperRaft CLI | `hyperraft-control` | HTTPS / REST |
| Admin API | Control Service | Java API |
| Control Service | embedded `hyperraft-client` | Java API / Control API |
| Business Application | embedded `hyperraft-client` | Java API / Business API |
| `hyperraft-client` | HyperRaft Node | Aeron UDP / Client Protocol |
| HyperRaft Node | HyperRaft Node | Aeron UDP / Raft Peer Protocol |
| Leader Replica | Learner Replica | Aeron UDP / Log Replication |
| Kafka Sink | Kafka | Kafka Producer Protocol |
| Snapshot / Archive Adapter | Object Storage | S3-compatible API |
| Prometheus | Metrics Endpoint | HTTP / Prometheus Scrape |

## 8. Dependency Rules

### Client

`hyperraft-client` is the unified SDK.

Business API and Control API share:

- routing;
- discovery;
- transport;
- timeout;
- retry;
- request/response infrastructure.

They do not share authorization semantics.

### Control Plane

```text
hyperraft-control
→ hyperraft-client Control API
```

`hyperraft-control` does not depend on `hyperraft-runtime`.

### Authorization

Possessing the SDK does not grant management authority.

Control operations require an authenticated Principal with the required Permission.

### Core

`hyperraft-core` does not depend on:

- Spring MVC;
- Kafka;
- Prometheus;
- registry clients;
- Control Plane;
- Storage implementation;
- Transport implementation.

### Spring MVC

Spring MVC belongs to `hyperraft-control` external Admin API.

Spring MVC annotations and types do not enter Core, Domain Model, Runtime Agents, Storage, or Transport.

### Sink

Kafka and other downstream integrations implement `hyperraft-sink-spi`.

Kafka dependencies do not enter Raft Core.

### Discovery

Registry-specific NodeDiscovery implementations remain adapters outside Core.

### Observability

Prometheus/Grafana integration remains outside Core.

Hot Path metric recording uses the internal observability contract defined by `12-Observability.md`.

## 9. Architecture Rules

```text
Business Application
→ hyperraft-client Business API
→ HyperRaft Cluster

Dashboard / CLI
→ hyperraft-control
→ hyperraft-client Control API
→ Authorization
→ HyperRaft Cluster
```

`hyperraft-client` is one SDK with different capability surfaces.

Business API provides only application traffic capabilities.

Control API provides management capabilities and requires explicit authorization.

Control Plane is a management product with Dashboard, Admin API, operational workflows, release management, and cluster management.

System Architecture does not define Agent/thread execution details; those belong to `thread-model/00-README.md`.

System Architecture does not define detailed Control Plane use-case sequencing; that belongs to `control-plane/` and `flows/`.
