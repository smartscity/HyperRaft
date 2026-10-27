# SOFA JRaft comparison

Current formal comparison: **NOT_RUN / NOT_COMPARABLE**. JRaft is pinned to 1.4.1.
The existing adapter is three nodes, one Group, native Bolt TCP and RocksDB with
sync log and sync metadata; HyperRaft uses Aeron UDP and durable segmented WAL.
Both share Counter input and return success after application. See the
[owning platform contract](../engineering/Benchmark-Platform.md).

The ten-minute authorization is for HyperRaft Quick only. No new paired timed
run is claimed. Historical paired smoke is linked from [results](RESULTS.md).

Formal comparison requires identical hardware/JDK/payload/concurrency/inflight,
Groups, warmup/measurement, durability and apply-success semantics. Use fresh
JVMs in alternating A/B/B/A blocks, at least three valid samples per engine,
and retain every failure and run order. The existing `compare_quick.py` runs
fixed A then B and always labels formal comparison NOT_COMPARABLE; it is not an
ABBA formal experiment. Multi-Group JRaft and distributed equivalence remain
unimplemented in the supported adapter. Native transports must be disclosed.

Keep reasonable default and equivalently constrained tuned configurations
separate. Differences within 5% need noise/dispersion analysis; do not announce
a winner. Restart/fault durability acceptance is required before a production
performance claim. No disabled fsync, reduced replicas or weakened consistency.
