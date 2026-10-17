# 05.13 Current type catalog

This is a navigation map for the current local implementation, not a freeze. Owning algorithms,
wire schemas, and persistence layouts remain in their respective class design
and format documents. The [Package Map](../04-Module-Architecture/13-Package-Map.md)
owns dependency direction.

| Concept | Current owner and representative types |
| --- | --- |
| Identities and topology | Core `ClusterId`, `NodeId`, `GroupId`, `SnapshotId`, `Node`, `Endpoint`; all identity values are String records. Discovery `HyperRaftDiscovery` and `Registry` supply Node topology. |
| Membership | Core bootstrap `Membership`; effective `GroupMembership`, `StableMembership`, `JointMembership`, `GroupMembershipConfig`, `CommittedRemoval`. Runtime `MembershipLog` owns effective local transitions. |
| Business contracts | Core `Command<R>`, `Query<R>`, `ReadConsistency`, `StateMachine`, `SnapshotStateMachine`, `StateMachineFactory`. StateMachine has generic apply/query methods. `WriteResult` is deprecated metadata, not the execute result. |
| Consensus and replication | Consensus `ReplicaRole`, election and commit rules; Replication leader/follower progress calculators; Runtime `ReplicaElection`, `LeaderReplicationSession`, `ReadIndexCoordinator`. |
| Durable storage | Storage `StorageConfig`, `LogStorage`/`FileLogStorage`, `ElectionMetadataStorage`, `SnapshotStorage`, `FileReplicaHostingCatalog`; their codecs own versioned bytes. |
| Transport | Transport `PeerTransport`, `PeerTransportProvider`, `TransportConfig`, `CommandCodec`, `QueryCodec`, peer and RPC codecs; Aeron adapter owns physical channels. |
| Runtime and Server | Runtime `ReplicaRuntime`, `ApplyCoordinator`, `WriteApplication`, `SnapshotService`, `ReplicaRecovery`; Server `HyperRaftServer`, `ServerConfig`, `ServerReplicaLifecycle`, bounded write/query completion trackers. |
| Client | `HyperRaftClient`, routing, request admission, Aeron client channel and Control client. |
| Control Plane | `PlacementPlanner`, `RebalanceExecutor`, `OperationRegistry`, `GroupAdministration`, Admin API handler and versioned views. |
| Observability | `ServerObservability`, typed `MetricId` catalog, observation facets, diagnostic/health registries and Prometheus exporter. |

Future Sink/Delivery concepts in Domain design have no current runtime or
Core API. They must not be inferred from this catalog as an implemented
capability. Likewise, Request/Response sketches in older design prose are not
a public Core protocol envelope in the current source; the actual peer and
client wire contracts live in Transport and its codecs.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 05.13 Type Catalog

This catalog remains aligned with `04-Module-Architecture`.

Primary shared contracts:

```text
Request<T>
Response<T>
MessageHeader
ResponseStatus

Endpoint
ClusterId                    (core.identity; stable String)
NodeId                       (core.identity; stable String)
GroupId                      (core.identity; stable String)
HyperRaftDiscovery            (io.hyperraft.discovery)
Registry                      (io.hyperraft.discovery; topology only)
ReadConsistency               (core.query)
Membership                    (core.membership.model)
MembershipState               (core.membership.model)
Member                        (core.membership.model)
MembershipRole              (core.membership.model)
MembershipChange              (core.membership.command)
MembershipChangeType          (core.membership.command)

HyperRaftClient

HyperRaftServer
ServerConfig
StateMachineFactory          (server.application)

TransportConfig
TransportProvider<C extends TransportConfig>
TransportClient
Connection                   (transport.connection; complete byte[] message send/receive)
TransportServer
AeronTransportConfig
RpcClient                    (transport.rpc; one per active Connection)
RpcServer                    (transport.rpc; Server request dispatch)
ProtocolCodec                (transport.rpc.codec; shared envelope codec)
PayloadCodec<T>              (transport.rpc.codec; one concrete payload type)
RequestHandler               (transport.rpc.handler)

StateMachine
Command
WriteResult (deprecated legacy metadata; execute returns Command<R> result R)
Query
Sink                         (runtime.sink; optional delivery integration)
RealTimeSink                 (runtime.sink)
AsyncSink                    (runtime.sink)

Vote
VoteResult                   (consensus.election; term + granted)
Replication
ReplicationResult

StorageConfig                 (storage.config; fixed record)
LogStorage
MetadataStorage
SnapshotStorage

GroupRuntime
ReplicaRuntime
ReplicaRole                 (consensus.leadership)
ReadIndexService            (runtime.group.read; internal batched ReadIndex)

MetricsRegistry
HttpMetricsExporter
HealthStatus
ObservabilityConfig
```

Starter adapter types (owned only by `io.hyperraft.spring.boot`): `HyperRaftProperties`, `HyperRaftAutoConfiguration`, `HyperRaftLifecycle`, and `HyperRaftMeterBinder`. See the [Starter design](15-Spring-Boot-Starter/00-Overview.md).

Client `ClientRouter` and `ConnectionManager` are package-private implementation components; they are not public routing or Transport SPIs. `Connection` is the Transport SPI handle returned by `TransportClient.connect(Endpoint)`; its contract is defined in [Client / Server Transport](06-Transport/02-Endpoint-Client-Server.md). The RPC types are in the existing `hyperraft-transport` module; their contracts are defined in [RPC / Codec / Handler](06-Transport/03-Message-Codec-Handler.md). Internal implementation types should remain package-private unless a cross-module contract requires otherwise.

The field contract for `StorageConfig` is defined in [Storage Configuration](05-Storage/05-Config.md); the generic Transport SPI signature is defined in [Transport SPI](06-Transport/01-SPI.md).

</details>
