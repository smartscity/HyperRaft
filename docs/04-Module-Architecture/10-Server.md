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
    ├── ApplicationDefinition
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
application binding
```

Server communication uses the shared protocol envelopes:

```text
Request<T>
Response<T>
```

Transport implementations are loaded through `hyperraft-transport` SPI.

One `HyperRaftServer` receives one `ApplicationDefinition` holding one shared `StateMachineFactory`. During assembly, Server calls `application.stateMachineFactory().create(groupId)` exactly once for each local Group/Replica and passes the distinct `StateMachine` to Runtime for lifecycle and recovery. Each instance owns private `ApplicationState`/MemoryDB. The factory may be shared; Server rejects a null or identity-reused StateMachine before admitting the affected Groups. Mutable instances must never be shared across Groups. Server performs no application-type lookup.

`ServerConfig` carries the local Core `Node`, shared `io.hyperraft.discovery.NodeDiscovery` for peer addresses, `TransportConfig`, and the fixed `StorageConfig` record. Server selects one active generic Transport provider named by `TransportConfig.provider()` and calls `createServer(node.endpoint(), config)` with its concrete config type. Server / Runtime directly initialize the default segmented-file `LogStorage`, `MetadataStorage`, and `SnapshotStorage` from `StorageConfig`; Runtime resolves replication peers through Discovery. No dependency on Client is required.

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
