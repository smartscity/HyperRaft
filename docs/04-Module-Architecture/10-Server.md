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

The current [ServerConfig API](../05-Code-Level-Design/10-Server/01-Server.md) accepts
Stable `GroupMembership` bootstrap values; recovered Snapshot/log state supersedes
those seeds. Lifecycle authorization can prepare a non-voting joining Replica before
effective membership admits it. Each local Replica receives isolated business state,
log and Snapshot storage; one shared factory/worker pool does not share mutable state.
