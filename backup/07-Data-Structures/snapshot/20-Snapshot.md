# Snapshot

**Purpose and usage.** Opaque, stable **business-state-only** value returned by [StateMachine.capture](../application/16-StateMachine.md) and passed to `StateMachine.restore`. **Package:** `api.snapshot`; **module:** `hyperraft-api`. A Snapshot contains the business representation needed to rebuild one StateMachine's private state. It exposes no GroupId, logIndex, term, appliedIndex, snapshotId, membership, manifest, wire bytes or persistence location.

```java
public interface Snapshot extends AutoCloseable {
    @Override void close();
}
```

The concrete business type may use an immutable copy, a frozen view or a pinned copy-on-write/MVCC representation. `capture()` returns a coherent value that remains stable while later Apply changes live state. SnapshotAgent uses the Group's already registered codec/profile to encode it off the StateAgent thread; Codec reconstructs a compatible Snapshot from verified, bounded storage bytes before StateAgent invokes `restore(snapshot)`. `restore` must establish StateMachine-owned state before returning and may not retain a borrowed Snapshot that Runtime will close. The business Snapshot is never the published recovery artifact. Codec selection and schema compatibility must be verified before decode; failure keeps the Group unavailable.

The Snapshot owner is StateAgent. It transfers a bounded read lease to SnapshotAgent, receives a terminal completion after the final encoder/local consumer, then calls `snapshot.close()` exactly once on its owner. A decoded Snapshot transfers from Codec to StateAgent before restore; StateAgent closes it after `restore` returns or fails. During shutdown all such Snapshots close before `StateMachine.close()`. The close method releases any pinned/off-heap business resources; the Runtime never assumes garbage collection will release them promptly. Archive holds only published encoded artifacts. No StateMachine method receives Raft metadata; the binding to the captured position lives in [SnapshotMetadata](22-SnapshotMetadata.md).
