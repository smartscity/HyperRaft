# HyperRaft Deployment and Data Plane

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

        RTS["Real-time Sink Publisher<br/>RealTimeSinkAgent"]
    end

    subgraph PUB["Async Publish Layer<br/>Non-voting"]
        L1["Learner<br/>Follow + Replay + Publish"]
        L2["Standby Learner<br/>Follow only"]
        AS["Async Sink"]
    end

    RT["MatchClient / Low-latency Consumer"]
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

    A -->|"Committed Command output"| RTS
    RTS -->|"Low-latency delivery"| RT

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

## 3. Data Plane

The Data Plane describes logical execution. Thread ownership belongs to `../08-thread-model/`.

```mermaid
flowchart LR
    CLIENT["hyperraft-client<br/>Business API"] -->|"Aeron UDP<br/>Client Protocol"| HR["HyperRaft Cluster"]
    HR --> LOG["Log / LogEntry"]
    LOG --> COMMIT["Commit"]
    COMMIT --> SA["StateAgent"]
    SA --> SM["StateMachine"]
    SM -->|"apply(Command)"| STATE["Private Application State"]

    SM -->|"capture()"| SNAP["Business Snapshot"]
    RT["Runtime SnapshotMetadata"] --> WORK["SnapshotWorkRecord"]
    SNAP --> WORK
    WORK -->|"Codec encode, Storage persist"| STORE["Published artifact"]

    SA -->|"recoverable Runtime output after Apply"| RTQ[["Real-time Sink Queue"]]
    RTQ --> RSA["RealTimeSinkAgent"]
    RSA --> RTS["Real-time Sink Adapter"]

    SA -->|"recoverable Runtime output after Apply"| AQ[["Async Sink Queue"]]
    AQ --> ASA["AsyncSinkAgent"]
    ASA --> AS["Async Sink Adapter"]
```

`StateMachine` owns application behavior and authoritative State mutation after commit.

StateAgent drives StateMachine lifecycle and captures a stable business Snapshot. Runtime stores Raft position in separate SnapshotMetadata; SnapshotAgent/Codec encode and StorageAgent persists the artifact. Query reads the same instance's private state under StateAgent ownership.

Sink consumes committed execution output only. Sink cannot mutate source authoritative State.

A Real-time Sink may send a new Command to another independent HyperRaft/JRaft Cluster, for example Account → `MatchPushSink` → Matching Cluster. The Matching Cluster is not a source Follower/Learner and owns its own consensus.

Async Sink handles Kafka/clearing/warehouse-style delivery.
