# Snapshot

`Snapshot` is the immutable Raft checkpoint position: `SnapshotId`, `GroupId`,
`lastIncludedIndex`, and `lastIncludedTerm`. The index is a completed business
apply position, never merely a committed log position. The term is the log term
at that index. `SnapshotId` is the lowercase SHA-256 digest of the payload bytes.
The storage manifest adds a format version, payload length, payload digest, and
manifest checksum; its schema is owned by [Snapshot Storage](../05-Storage/03-Snapshot.md).

`SnapshotStateMachine` is an optional capability separate from the base
`StateMachine` API. On the Group's State stripe, `capture()` returns an immutable
point-in-time `SnapshotImage`. The image writes its bytes to a stream on shared
storage execution, so the stripe does no file I/O. `readSnapshot(InputStream)`
prepares an image off the stripe; `restore(SnapshotImage)` atomically installs it
on the stripe. Applications own the encoding and the immutable image. HyperRaft
does not serialize arbitrary Java objects or materialize the payload as one
`byte[]`.

An image must remain stable until persistence completes. Capture and restore
are serialized with apply and query. A restore failure makes that Group's apply
owner unavailable; startup restore failure prevents protocol admission.
