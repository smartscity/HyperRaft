# 04.10 hyperraft-server

## Responsibility

Owns the embeddable `HyperRaftServer` facade, Server configuration and
assembly, hosted Replica lifecycle, and typed Client RPC completion. Consensus,
replication, and durable formats remain in their owning modules.

## Package ownership

| Package | Current role |
| --- | --- |
| `io.hyperraft.server` | Facade, Server/Replica assemblers, hosting, lifecycle and observation decorators. |
| `io.hyperraft.server.config` | `ServerConfig`, typed-write settings, and shared executor ownership. |
| `io.hyperraft.server.rpc` | Client request routing, admin request execution, transport responses and service lifecycle. |
| `io.hyperraft.server.write`, `.query` | Bounded per-Group completion and query process owners. |

`ServerConfig` currently includes a nonempty map of locally configured
bootstrap Groups, Discovery, Election, Transport, Storage, and Observability
settings. Startup validates the local Node and membership against Registry
facts, opens local durable storage, recovers effective membership, and starts
only the locally hosted Replicas. The map is an existing public configuration
input, not a configuration-free hosting proposal. Dynamic Group hosting is separately
owned by `ServerReplicaLifecycle`.

`StateMachineFactory` is the Core `io.hyperraft.core.state` contract. A typed
Server can receive that factory and creates a distinct StateMachine for each
hosted Group before replay. Runtime owns apply/recovery execution, and Server
owns the client-visible completion path. Other `HyperRaftServer.create` and
`createTyped` overloads are listed in the [Server class design](../05-Code-Level-Design/10-Server/01-Server.md).

## Dependencies

The direct Gradle module dependencies are Core, Discovery, Observability,
Runtime, Storage, Tools, Transport, and Transport-Aeron. The Server uses the
Aeron implementation for its current Client RPC service; it does not import
Client or Control Plane internals. The [Package Map](13-Package-Map.md) owns
the canonical dependency direction.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

Transport implementations are loaded through `hyperraft-transport` SPI. `HyperRaftServer.create(ServerConfig, StateMachineFactory, Collection<PayloadCodec<?>>)` receives the application's payload codecs directly. Server assembly combines them with framework-owned Raft codecs in a `ProtocolCodec` that already includes Core codecs, and rejects duplicate type IDs or Java types. After local Replicas recover, Server hands the selected `TransportServer`, assembled codec, and Runtime `RequestHandler` to `RpcServer`. RPC starts acceptance only when the hosted Replicas are ready, then decodes/dispatches requests and encodes responses. Transport itself moves complete encoded messages and owns no Request/Response semantics.

One `HyperRaftServer` receives one shared `StateMachineFactory` directly. `ServerConfig` does not carry desired Placement or a Node-local GroupId list. Server recovers local Replicas from persisted metadata and effective Membership; a newly provisioned Group requires explicit first-creation authorization using the Control Plane's deterministic desired placement. The Control Plane validates desired Cluster/Node topology; Server does not infer it from Discovery. Only a local Node in effective Membership hosts that Group. Server then calls `stateMachineFactory.create(groupId)` exactly once per local Replica and passes the distinct instance to Runtime. Unhosted Groups create no StateMachine, Replica, or Group storage directory. A null or reused mutable instance fails startup before service opens.

`ServerConfig` carries the local Core `Node`, shared `io.hyperraft.discovery.HyperRaftDiscovery` for Cluster/Node topology, `TransportConfig`, and the fixed `StorageConfig` record. Server selects one active generic Transport provider named by `TransportConfig.provider()` and calls `createServer(node.endpoint(), config)` with its concrete config type. Server assembles the current atomic-image `FileLogStorage`, election metadata storage, and Group-local `FileSnapshotStorage` from `StorageConfig`; Runtime resolves effective replication peers through Registry topology. No dependency on Client is required.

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

</details>
