# 05.04 hyperraft-replication

```text
io.hyperraft.replication
├── leader    # LeaderReplication, ReplicationProgress/Tracker, ReplicationBatch
└── follower  # FollowerReplication and immutable validation Decision
```

Protocol usage:

```text
Request<Replication>
Response<ReplicationResult>
```

`Replication` carries `leaderId`; its request header carries `clusterId` and a non-null `groupId` for the Group identity.

Replication protocol values belong to Core. Progress identifies peers by Core
`NodeId`. Server assembly supplies topology to Runtime `ReplicaTopology`, which
resolves peer endpoints before handing them to Transport. Replication imports
neither Client nor Discovery and never owns a network connection.
