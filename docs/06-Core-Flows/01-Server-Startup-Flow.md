# Server startup flow

This flow describes the current `ServerConfig` and `HyperRaftServer` assembly
boundary. Class signatures belong to the [Server design](../05-Code-Level-Design/10-Server/01-Server.md);
Storage, Membership, and wire formats remain in their owning documents.

```mermaid
sequenceDiagram
    participant App as Application / Spring adapter
    participant Asm as ServerAssembler
    participant Cat as Hosting catalog and Storage
    participant State as ApplyCoordinator
    participant Replica as ReplicaRecovery / ReplicaRuntime
    participant Life as ServerLifecycle
    participant Snap as SnapshotService
    participant Peer as PeerService
    participant Client as ClientService
    participant Obs as ServerObservability

    App->>Asm: create or createTyped(ServerConfig)
    Asm->>Cat: validate configured bootstrap Groups and local durable hosting
    Asm->>Cat: open per-Group log and Snapshot storage
    Asm->>State: assign hosted Groups to fixed State stripes
    Asm->>Replica: recover durable term/log/membership and committed StateMachine state
    Replica-->>Asm: ready local Replicas
    Asm->>Life: compose shared resources, Peer/Client services and observation
    App->>Life: start()
    Life->>State: start shared State workers
    Life->>Snap: start shared Snapshot worker
    Life->>Peer: start peer transport and Replica agents
    Life->>Client: start bounded Client/Admin RPC
    Life->>Obs: start local sampler/exporter if enabled
    Life-->>App: RUNNING
```

`ServerConfig` carries the local Node, configured bootstrap Group map,
Discovery registry, Election settings, Transport, Storage and Observability.
The durable hosting catalog selects local Replica lifecycles, including prepared
joiners. Recovered effective membership and admission govern protocol participation;
Registry topology cannot reconstruct or change Raft membership. Typed assembly accepts a map of
Group StateMachines or a Core factory. A factory is called once for each
hosted typed Group, and identity reuse is rejected. Recovery completes before
normal peer and Client traffic begins.

`ServerLifecycle` creates the shared managed executors during `start`, binds
the State/peer/client owners to them, then starts Observability. It marks
`RUNNING` only after these steps succeed. If start fails, the lifecycle owner attempts all applicable cleanup steps
and retains cleanup failures as suppressed exceptions. Its explicit shutdown
order is Client service, Snapshot service, State apply, peer service, shared
resources, peer finalization, then Observability; it is not a generic reversal
of the start sequence. No worker or
exporter is created per Group. The current Spring adapter selects Raft-only
or typed assembly from the available Beans; it does not compute Placement.

## Deprecated historical design

> **Deprecated** as current design. See [current owning design](../05-Code-Level-Design/10-Server/01-Server.md);
> historical API sketches below do not define runtime or membership behavior.

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Deprecated historical sketch; current contracts are linked above</summary>

# Server Startup Flow

## Assembly

```mermaid
sequenceDiagram
    participant APP as Application or Spring Starter
    participant S as HyperRaftServer
    participant C as ServerConfig
    participant SMF as StateMachineFactory
    participant PC as Application PayloadCodecs

    APP->>S: 1. create(config, stateMachineFactory, applicationPayloadCodecs)

    S->>C: 2. validate Cluster/Node, Discovery, Transport, Storage

    S->>SMF: 3. retain shared factory
    S->>PC: validate codec type IDs and Java types, combine with Raft codecs and built-in Core codecs
```

Configured GroupIds describe the logical deployment, not this Node's
assignment. Desired Placement is calculated by Control Plane
`GroupManagement`; startup uses effective Membership for existing
Groups.

------------------------------------------------------------------------

## Transport Initialization

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant TP as TransportProvider

    S->>TP: 4. create TransportServer(node.endpoint, transportConfig)

    TP-->>S: 5. TransportServer created (not accepting traffic)

    S->>S: 6. keep transport inactive
```

Transport is created before business traffic is enabled. It remains
inactive until hosted Replicas are ready.

------------------------------------------------------------------------

## Storage Open

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant ST as Segmented-file Storage

    S->>ST: 7. open storage paths

    alt storage does not exist

        S->>ST: 8. create storage structure

        ST-->>S: 9. empty storage ready

    else existing storage

        S->>ST: 8. load storage metadata

        S->>ST: 9. validate storage format

        ST-->>S: 10. existing storage ready

    end
```

Storage opening does not restore Groups. It only prepares durable
storage facilities.

------------------------------------------------------------------------

## Local Metadata Recovery

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant ST as Storage

    S->>ST: 11. scan local Replica metadata

    ST-->>S: 12. hosted Replica records

    S->>S: 13. identify local Groups
```

Local metadata is recovery evidence, not authority to create new Groups.

------------------------------------------------------------------------

## Replica Recovery

Startup uses configured hosted Groups. [Local Recovery](02-Local-Recovery-Flow.md)
covers the no-Snapshot path. If a published Snapshot exists, recovery validates
and restores it before replaying only the committed tail.

```mermaid
sequenceDiagram
    participant S as ServerAssembler
    participant ST as FileLogStorage
    participant SMF as StateMachineFactory
    participant RC as ReplicaRecovery
    participant AG as ApplyGroup
    participant RT as ReplicaRuntime

    loop each configured hosted Group
        S->>ST: open and validate atomic log image
        S->>SMF: create(groupId) once
        SMF-->>S: fresh, isolated StateMachine
        S->>RC: recover(metadata, log, business applier, Snapshot store, machine)
        RC->>RC: restore valid Snapshot, reconcile log boundary
        RC->>RC: replay committed tail only
        RC-->>S: RecoveryResult or typed failure
        S->>AG: install actual replayed appliedIndex
        S->>RT: assemble with recovered election state
    end
```

Recovery rules:

-   Recovery completes before State workers and peer/client admission start.
-   Empty Group storage starts with term, vote, log, commit, and applied index zero.
-   Existing Groups may have a durable uncommitted suffix; replay stops at the
    persisted committed boundary.
-   Corrupt or conflicting Snapshot, metadata, log, or failed replay blocks activation.
-   A restarted follower uses ordinary replication or InstallSnapshot if the
    Leader has compacted the needed prefix.

------------------------------------------------------------------------

## Group Activation

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant RT as ReplicaRuntime
    participant RPC as RpcServer
    participant TS as TransportServer

    S->>RT: 21. verify recovered Replica state

    RT-->>S: 22. Replica ready

    S->>RT: 23. enable heartbeat

    S->>RT: 24. enable election

    S->>RPC: 25. construct with TransportServer, ProtocolCodec, RequestHandler
    S->>RPC: start()
    RPC->>TS: start listener and accept() loop
    TS-->>RPC: inbound logical Connections
    RPC-->>S: 26. ready to handle requests
```

Each Group independently participates in Raft:

-   Leader election is limited to effective VOTER Members.
-   Learners recover state but do not participate in elections.
-   Membership changes are managed by Control Plane operations.
-   `HyperRaftDiscovery.registry()` supplies Cluster/Node topology and peer Endpoints, never membership or Replica roles.
-   `TransportConfig.provider()` selects the active transport
    implementation.
-   Storage uses the fixed segmented-file implementation.
-   `RpcServer` starts the Transport listener only after hosted Replicas are ready; it decodes Request/Response while `TransportServer` moves complete byte arrays.

------------------------------------------------------------------------

## Server Ready

```mermaid
sequenceDiagram
    participant S as HyperRaftServer

    S->>S: 27. verify hosted Replicas ready

    S->>S: 28. mark Server ready
```

------------------------------------------------------------------------

## New Group Bootstrap (Separate Lifecycle)

```mermaid
sequenceDiagram
    participant CP as Control Plane
    participant S as HyperRaftServer
    participant ST as Storage

    CP->>S: 29. create Group with Placement decision

    S->>ST: 30. persist initial STABLE Membership

    S->>S: 31. create Replica runtime

    S->>S: 32. enter normal recovery flow
```

New Group creation is triggered by Control Plane and is not inferred
from empty local storage.

</details>
