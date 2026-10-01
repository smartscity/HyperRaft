# 05.13 Type Catalog

This catalog remains aligned with `04-Module-Architecture`.

Primary shared contracts:

```text
Request<T>
Response<T>
MessageHeader
ResponseStatus

Endpoint
NodeDiscovery                 (io.hyperraft.discovery)
ConfigNodeDiscovery           (io.hyperraft.discovery)
ReadConsistency               (core.query)
Membership                    (core.membership.model)
MembershipState               (core.membership.model)
Member                        (core.membership.model)
MemberRole                    (core.membership.model)
MembershipChange              (core.membership.command)
MembershipChangeType          (core.membership.command)

HyperRaftClient
ClientConfig

HyperRaftServer
ServerConfig
ApplicationDefinition        (server.application)
StateMachineFactory          (server.application)

TransportConfig
TransportProvider<C extends TransportConfig>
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

StorageConfig                 (storage.config; fixed record)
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

The field contract for `StorageConfig` is defined in [Storage Configuration](05-Storage/05-Config.md); the generic Transport SPI signature is defined in [Transport SPI](06-Transport/01-SPI.md).
