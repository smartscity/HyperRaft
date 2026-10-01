# 05.13 Type Catalog

This catalog remains aligned with `04-Module-Architecture`.

Primary shared contracts:

```text
Request<T>
Response<T>
MessageHeader
MessageScope                 (core.protocol)
ClusterScope                 (core.protocol)
GroupScope                   (core.protocol)
ResponseStatus

Endpoint
NodeDiscovery                 (io.hyperraft.discovery)
ConfigNodeDiscovery           (io.hyperraft.discovery)
ReadConsistency               (core.query)
MembershipChange              (core.membership)
MembershipChangeType          (core.membership)

HyperRaftClient
ClientConfig

HyperRaftServer
ServerConfig

TransportConfig
TransportProvider
TransportClient
TransportServer
AeronTransportConfig

StateMachine
Command
WriteResult
Query

Vote
VoteResult
Replication
ReplicationResult

StorageConfig                 (storage.config)
LogStorage
MetadataStorage
SnapshotStorage

GroupRuntime
ReplicaRuntime

MetricsRegistry
HttpMetricsExporter
HealthStatus
ObservabilityConfig
```

Internal implementation types should remain package-private unless a cross-module contract requires otherwise.
