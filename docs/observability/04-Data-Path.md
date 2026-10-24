# Data path signals

`ObservedLogStorage` decorates the durable `LogStorage` port in the Server
assembly. It records completed appends and truncations after the delegate
returns. Append payload bytes exclude file framing and metadata writes;
`storage_write_duration_seconds` covers the complete durable append call.
It is not a substitute for a dedicated force timing signal. The decorator
is absent when metrics are disabled.

The decorator also publishes segment count and active segment logical bytes
after successful mutations. These are node totals of logs opened during this
Server lifetime, assembled from per-Group owner snapshots; scrape does not
read the filesystem. Storage backpressure counts rejected durable task
submissions to the shared bounded executor. Storage corruption counts typed
segmented-log corruption during open or recovery, not every application
exception.

The segmented log's owning `LogSegment`, `SegmentCatalog`, and `log.meta`
`AtomicStorageFile` report physical writes, successful force calls and their
durations, segment rotations, and bytes removed by truncation/deletion through
one failure-isolated Storage port. The Server adapts this port to prebound
node metrics. Force timing excludes application-level queue wait and includes
only `FileChannel.force`; it covers log segments and `log.meta` file/directory
forces, not unrelated Snapshot or election files. The physical byte counter
includes encoded segment records, segment headers, and `log.meta` images.

`ObservedCommittedEntryApplier` records actual DATA entry business apply
completion or failure, including startup replay. It does not count NO_OP or
configuration entries. The slow apply counter uses an initial 50 ms
observation threshold for either completion or failure, independent of
protocol deadlines. ReadIndex reports quorum barrier completion; the client
RPC result metric reports the user-visible linearizable read outcome.
Those are different boundaries. Client durations start at server admission
and end when a terminal server response is produced; they do not include
client-side retry or network transit. `StateQueryObservation` records the
actual `StateMachine.query` call on its State stripe, including throwing
invocations; it excludes the ReadIndex barrier, queue wait, codec work, and
transport transit. Slow-query counts use the configured threshold.

`hyperraft_state_queue_wait_seconds` measures admission to execution on the
existing State stripe for Apply, Query, Snapshot and progress work. Work
discarded at shutdown contributes no sample; a cancelled query consumed by a
running stripe still contributes its queue residence. The timestamp travels
with the owning work item, and the node histogram is bound once. It excludes
business callback duration and does not add per-Group labels.

`hyperraft_storage_queue_wait_seconds` measures ReplicaStorage submission to
execution on its shared worker, separately from append/force duration. Rejected
or never-started work has no sample. It covers ReplicaStorage reads and
mutations, not independent SnapshotService or startup replay submissions.
Disabled observation avoids queue-timing clock reads and storage wrappers.

These two node-level histograms add no label dimensions and leave the eight
per-Group gauges unchanged. End-to-end encoding, RPC transit and per-request
quorum-commit timing are not inferred by subtracting unrelated histogram
quantiles. Commit-to-apply index lag and per-Group progress are available from
the existing gauges; elapsed-time fairness and allocation attribution require
a separate bounded profiling/Benchmark run.

`SnapshotService` records completed manual capture, failure reason,
duration, and latest successful payload size. The follower install session
owns a terminal measurement from first accepted chunk through activation,
failure, or abandonment. Successfully stored chunk payload bytes are counted
separately from capture bytes; already applied baselines do not count as a
new install. `ReplicaRecovery`
records terminal recovery and successful committed DATA replay entries/bytes.
A recovery failure still aborts Server assembly under the existing safety rule.

The current repository has no real-time or async Sink runtime. The Sink
metrics named in the catalog are not registered, and the Sink dashboard
contains a scope note rather than fabricated data. Rebalance metrics require
an exporter in the independent Control Plane process and remain unregistered
in this Server phase. Server-hosted membership and leadership transfer
observations have live owner hooks.
