# 05.13 Current type catalog

This is a navigation map for the current local implementation, not a freeze. Owning algorithms,
wire schemas, and persistence layouts remain in their respective class design
and format documents. The [Package Map](../04-Module-Architecture/13-Package-Map.md)
owns dependency direction.

| Concept | Current owner and representative types |
| --- | --- |
| Identities and topology | Core `ClusterId`, `NodeId`, `GroupId`, `SnapshotId`, `Node`, `Endpoint`; all identity values are String records. Discovery `HyperRaftDiscovery` and `Registry` supply Node topology. |
| Membership | Core `GroupMembership`, sealed `MembershipConfiguration`, `StableMembership`, `JointMembership`, `GroupMembershipConfig`, `CommittedRemoval`; Stable bootstrap uses the same values. Runtime `MembershipLog` owns effective local transitions. |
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
