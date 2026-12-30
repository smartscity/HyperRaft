# Follower replication

`FollowerReplication.inspect(LogStorage, Replication)` validates the retained
prefix, finds the first differing incoming entry, rejects replacement of a
committed prefix and returns an immutable `Decision`. A duplicate matching
prefix does not truncate an unrelated later suffix. The returned commit is
monotonic and capped at the prefix actually matched by this request, not the
follower's unrelated local tail.

`FollowerAppendFlow` owns term/leader checks and delegates the potentially cold
comparison and `replaceSuffix` to `ReplicaStorage`. It sends successful ACK
only after durable completion on the Replica owner. Snapshot installation
blocks ordinary append until its boundary is activated. Storage owns the
[publication and recovery order](../05-Storage/07-Segmented-Log-Format.md).

There is no current `FollowerReplication.accept` disk-writing protocol API;
validation, synchronous Storage operations and Runtime orchestration retain
their existing boundaries.

An exact matching tail has no retained suffix to compare. Inspection
returns the immutable incoming entries with commitment capped at the
matched end and floored by the existing commit. A prefix below the tail
still requires conflict detection.

For a full follower barrier the dispatcher may authorize one same-term
extension at the inbox head. After the first inspection the worker can
claim that extension only under the same queue and stop checks as the
dispatcher. The storage decision joins the two original ranges directly.
Each contributes only its own capped commitment. A changed first boundary
fails closed. The writer cannot send replies. The dispatcher retains
each request ID and replies in order after the force.
