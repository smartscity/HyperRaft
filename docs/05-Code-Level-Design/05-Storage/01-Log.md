# Log Storage

`LogStorage` is the stable Group-local, synchronous Raft log port. Current
methods include single and list `append`, `entry`, `entries`, `term`,
`lastIndex`, `lastTerm`, `commitIndex`, `commit`, `truncateSuffix`,
`replaceSuffix`, `compactPrefix`, and `installSnapshot`, together with the
retained boundary accessors. The implementation does not expose segment files,
channels, or byte buffers to Consensus, Replication, or Runtime.

`append(List<LogEntry>)` forces the new records and publishes the durable last
index before returning. It can advance `lastIndex` without advancing
`commitIndex`. `commit` only publishes a higher durable commit boundary after
the Raft quorum or follower leader-commit rule. Recovery replays only through
the persisted commit index. Page-cache write alone never authorizes a follower
ACK or leader local durability completion. Runtime submits blocking mutations
and cold replication reads to its shared storage executor; the Replica owner
receives completions and sends protocol responses.

`NO_OP` and `CONFIGURATION` remain ordinary durable log records with distinct
kind codes. A `NO_OP` advances commit/apply position but is never decoded as an
application Command. Snapshot compaction retains a logical index/term boundary
even after whole obsolete segments are deleted. `installSnapshot` keeps a
matching suffix and rejects destruction of conflicting committed history.

The [Segmented Log Format](07-Segmented-Log-Format.md) is the single source of
truth for the default v1 layout, record codes, checksums, crash ordering,
legacy image migration, and recovery validation. The optional
[publication journal](08-Publication-Journal.md) reuses v1 segment records.
`LogOpening` selects one layout at open. `FileLogStorage` serializes
mutations and exposes durable logical bounds only after that layout returns.

## Optional publication of an older commit

`PrefixCommitStorage` extends the existing port for adapters that can read
published term and index metadata from memory during a monotonic write.
Its `appendWithCommit` operation accepts a nonempty batch and a nonblocking
supplier of a quorum-qualified **older** prefix. The built-in file adapter
and Server observation decorator support it. Other adapters retain separate
append and commit calls and do not perform speculative admission during commit.
The [format contract](07-Segmented-Log-Format.md#write-and-crash-model)
defines the bounds, sampling point and failure behavior.

`appendAtPublication` defaults to that same after-force operation. A journal
can instead sample the eligible prefix immediately before writing the combined
frame. It cannot authorize a commit of entries in the batch being written.
Calling `appendWithCommit` directly still enforces after-force sampling on
both layouts. A late quorum decision is rechecked by the dispatcher.

## Optional durable memory replication view

`LogStorage.tryReadReplicationBatch(nextIndex, maxEntries, maxBytes)` is an
additive capability; adapters default to MISS. `ReplicationLogBatch` carries
contiguous immutable entries and the matching prefix index/term. The view may
include locally durable uncommitted entries. It never reads files, waits for the
FileLogStorage mutation monitor, or performs a cold fallback. The existing
bounded recent-entry owner supplies payloads and prefix identity; metadata
identity and destructive-mutation generation validate one coherent view.

Runtime may consume a hit during a classified Leader APPEND or COMMIT, whose old durable
prefix is unchanged. Destructive mutation, snapshots, term persistence and other
storage operations remain barriers. A returned view cannot be retained across
those transitions. MISS uses the existing shared I/O worker. One legal oversized
entry can exceed the batch-byte target, matching the existing bounded batch
policy; payload size is still limited by the log contract. The Server observation
decorator delegates this capability without changing its semantics.

## Optional committed cache cursor

`LogStorage.tryReadCommittedBatch(fromInclusive, toInclusive)` defaults to
an empty iterator. This additive capability allows existing adapters to
retain single reads. It differs from `entries`, which can perform a cold
read of the entire range, and from a replication view that can include
uncommitted entries.

The file adapter returns an iterator only for a complete retained,
committed hit in the bounded recent-entry cache. It checks the metadata
identity again after lookup. Each consumption checks the poisoned-owner
guard and rejects a compacted identity. No cache or mutation lock is
held during application. The [State worker](../08-Runtime/03-State-Storage.md)
owns the cursor for at most one drain and serializes snapshot installation.
The Server observation decorator delegates the same capability.
