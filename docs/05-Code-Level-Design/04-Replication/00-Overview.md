# 05.04 hyperraft-replication

```text
io.hyperraft.replication
├── Replication
├── ReplicationResult
├── leader
├── follower
├── progress
└── conflict
```

Protocol usage:

```text
Request<Replication>
Response<ReplicationResult>
```

`Replication` carries `leaderId`; its request header carries `clusterId` and a non-null `groupId` for the Group identity.

Replication progress identifies peers by Core `NodeId`. Runtime uses `io.hyperraft.discovery.HyperRaftDiscovery.registry().nodes()` to obtain `Node.endpoint()` before handing the address to Transport; the Replication module imports neither Client nor Discovery.
