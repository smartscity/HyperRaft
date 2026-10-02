# 04.10 hyperraft-server

## Responsibility

Embeddable HyperRaft Server entry point and module assembly.

## Package Layout

```text
io.hyperraft.server
├── HyperRaftServer
│
├── config
│   └── ServerConfig
│
└── application
    └── StateMachineFactory
```

## Boundary

Does not contain:

```text
Consensus implementation
Replication implementation
Storage implementation
Transport-specific implementation
Runtime Flow / Coordinator implementation
Request / Response definitions
```

`HyperRaftServer` is the single Server entry point and is responsible for:

```text
create
start
stop
close
module assembly
StateMachineFactory binding
```

Server communication uses the shared protocol envelopes:

```text
Request<T>
Response<T>
```

Transport implementations are loaded through `hyperraft-transport` SPI.

One `HyperRaftServer` receives one shared `StateMachineFactory` directly. `ServerConfig` does not carry desired Placement or a Node-local GroupId list. Server recovers local Replicas from persisted metadata and effective Membership; a newly provisioned Group requires explicit first-creation authorization using the Control Plane's deterministic desired placement. The Control Plane validates desired Cluster/Node topology; Server does not infer it from Discovery. Only a local Node in effective Membership hosts that Group. Server then calls `stateMachineFactory.create(groupId)` exactly once per local Replica and passes the distinct instance to Runtime. Unhosted Groups create no StateMachine, Replica, or Group storage directory. A null or reused mutable instance fails startup before service opens.

`ServerConfig` carries the local Core `Node`, shared `io.hyperraft.discovery.HyperRaftDiscovery` for Cluster/Node topology, `TransportConfig`, and the fixed `StorageConfig` record. Server selects one active generic Transport provider named by `TransportConfig.provider()` and calls `createServer(node.endpoint(), config)` with its concrete config type. Server / Runtime directly initialize the default segmented-file `LogStorage`, `MetadataStorage`, and `SnapshotStorage` from `StorageConfig`; Runtime resolves effective replication peers through Registry topology. No dependency on Client is required.

## Dependencies

```text
hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-runtime
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── hyperraft-tools
```
