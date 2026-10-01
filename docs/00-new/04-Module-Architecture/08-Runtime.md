# 04.08 hyperraft-runtime

## Responsibility

Coordinates the HyperRaft Server Runtime.

## Scope

```text
Group Runtime
Replica Lifecycle
Consensus coordination
Replication coordination
State execution
Storage coordination
Snapshot coordination
Sink delivery coordination
Recovery
```

Later runtime components such as:

```text
StateAgent
StorageAgent
SnapshotAgent
SinkAgent
```

belong primarily here.
