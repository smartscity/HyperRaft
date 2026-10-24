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
