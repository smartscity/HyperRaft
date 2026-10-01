# 05.13 Type Catalog

This catalog remains aligned with `04-Module-Architecture`.

Primary shared contracts:

```text
Request<T>
Response<T>
MessageHeader
ResponseStatus

Endpoint

HyperRaftClient
ClientConfig
NodeDiscovery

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