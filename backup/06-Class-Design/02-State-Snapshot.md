# State and Snapshot Classes

The [StateMachine SPI](../07-Data-Structures/application/16-StateMachine.md) owns its private business state. The [Snapshot contract](../07-Data-Structures/snapshot/20-Snapshot.md) is a stable business-only captured view; StateAgent owns lifecycle and position selection, while Runtime owns [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md).

```mermaid
classDiagram
class StateMachine {
  <<interface>>
  +initialize() void
  +apply(Command) void
  +query(Query) Result
  +capture() Snapshot
  +restore(Snapshot) void
  +close() void
}
class Snapshot {
  <<interface>>
  +close() void
}
class SnapshotMetadata {
  +snapshotId String
  +logIndex long
  +term long
  +appliedIndex long
}
class SnapshotWorkRecord
class StateAgent {
  +recoverGroup() void
  +captureAtFinalizedIndex() void
  +closeGroup() void
}
StateAgent --> StateMachine : single owner per Group
StateMachine --> Snapshot : capture stable business view
StateAgent --> SnapshotMetadata : bind fixed applied boundary
SnapshotWorkRecord --> Snapshot : bounded read lease
SnapshotWorkRecord --> SnapshotMetadata : separate Runtime position
```

StateAgent calls the registered Supplier once per local Group, then `initialize()`, optional verified `restore(snapshot)`, committed replay and readiness. On failure it closes the instance. At capture, StateAgent fixes appliedIndex, calls `capture()`, and Runtime binds separate metadata before SnapshotAgent/Codec encode and StorageAgent publish the recoverable artifact. StateAgent closes each business Snapshot after its last consumer and before calling `StateMachine.close()`; physical serialization and persistence remain outside the business callback.
