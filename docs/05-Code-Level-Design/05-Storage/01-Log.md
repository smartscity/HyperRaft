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

The existing `replaceSuffix(oldLast, replacement, newCommitIndex)` operation also
supports an append-only publication when oldLast equals the current durable last
index. In that subset `truncateSuffix(oldLast)` performs no mutation, replacement
records are forced, and one metadata publication advances last and commit together.
Runtime's combined normal-write command uses only that subset and requires its
owner-qualified commit target to be within the durable prefix before the append.
Storage retains its full validation and failure-poisoning rules; no new format or
quorum authority is introduced. An absent compatible append uses ordinary `commit`.

`NO_OP` and `CONFIGURATION` remain ordinary durable log records with distinct
kind codes. A `NO_OP` advances commit/apply position but is never decoded as an
application Command. Snapshot compaction retains a logical index/term boundary
even after whole obsolete segments are deleted. `installSnapshot` keeps a
matching suffix and rejects destruction of conflicting committed history.

The [Segmented Log Format](07-Segmented-Log-Format.md) is the single source of
truth for the current file layout, record codes, checksums, crash ordering,
legacy image migration, and recovery validation.

`LogStorage` also extends `AutoCloseable`, with an idempotent default no-op close
for adapters without retained resources. FileLogStorage retains one metadata
journal descriptor and at most one active data writer. Its owner must stop and
drain Runtime/State access before close, including failed assembly and dynamic
Group removal. FileLogStorage rejects subsequent use and releases both handles
even if one close fails; failures are unchecked and aggregated with suppression.
The v2 guard/journal migration rejects old binaries instead of allowing a stale
metadata snapshot to silently truncate acknowledged data. Current implementation
and validation evidence are tracked in the
[five-stage revision](../../engineering/Write-Pipeline-Five-Stages-2026-11-12.md);
focused gates do not constitute a proof of full protocol safety or a performance result.

## File implementation construction

`FileLogStorageOptions(segmentBytes, observer, writeBuffers)` groups immutable
physical construction choices without adding configuration or Raft state. The
options constructor borrows the supplied LogWriteBuffers; all previous public
constructors retain behavior and own one local slot. FileLogStorage releases only
its owned pool, after mutation users are drained. The injected DurableFileIo
test constructor retains the same ownership rule. Buffer lifecycle and unchanged
durability ordering are defined by the [segmented format owner](07-Segmented-Log-Format.md).

## Optional durable memory replication view

`LogStorage.tryReadReplicationBatch(nextIndex, maxEntries, maxBytes)` is an
additive capability; adapters default to MISS. `ReplicationLogBatch` carries
contiguous immutable entries and the matching prefix index/term. The view may
include locally durable uncommitted entries. It never reads files, waits for the
FileLogStorage mutation monitor, or performs a cold fallback. The existing
bounded recent-entry owner supplies payloads and prefix identity; metadata
identity and destructive-mutation generation validate one coherent view.

Runtime may consume a hit during a classified Leader APPEND, whose old durable
prefix is unchanged. Destructive mutation, snapshots, term persistence and other
storage operations remain barriers. A returned view cannot be retained across
those transitions. MISS uses the existing shared I/O worker. One legal oversized
entry can exceed the batch-byte target, matching the existing bounded batch
policy; payload size is still limited by the log contract. The Server observation
decorator delegates this capability without changing its semantics.

### Closed-handle diagnostics

After server-owned file handles are drained and closed, the last published
immutable metadata (last/committed/boundary indices and boundary term) remains
readable for stopped Replica/Apply diagnostics. Closing does not publish a new
durable state. Payload access, segment reads and mutations still reject closed
handles; metadata visibility does not reopen storage or authorize protocol work.
