# Segmented Raft Log: Format and Durability Source of Truth

This document owns the binary format, durability order, and recovery rules of the
default v1 `FileLogStorage` layout. The opt-in
[publication journal](08-Publication-Journal.md) reuses this segment format
for its checkpoint. `LogStorage` remains the synchronous Storage port. Runtime
submits blocking operations to its existing shared storage executor. No per-Group
worker, RocksDB dependency, mmap, or compression is added by this storage format.
The optional physical I/O observer reports completed operations without changing
the format or durability order; its metric mapping is owned by Observability.

## Storage audit and object ownership

The previous `FileLogStorage` held one immutable `LogState` containing every
retained `LogEntry`. A single append, an N-entry batch, commit-index advance,
suffix replacement, or prefix compaction encoded and replaced the whole
`log.data` image. Every mutation forced the temporary image, atomically renamed
it, and forced the directory. Thus one append and one commit each wrote all
retained payload bytes, while a batch wrote that history once plus the batch.
Startup read the entire bounded 64 MiB image into memory. Snapshot bytes were
already separate and streamed by `FileSnapshotStorage`.

The current owners are:

| Owner | Responsibility |
| --- | --- |
| `FileLogStorage` | Group-local Raft bounds, mutation ordering, stable `LogStorage` facade |
| `DurableLogMetadata` | Versioned, checked small metadata and its atomic publication |
| `SegmentCatalog` | Deterministic discovery, segment ordering, rotation, indexed lookup, deletion |
| `LogSegment` | One contiguous range, primitive offset/term arrays, channel-scoped I/O |
| `LogRecordCodec` | Header/record encoding and integrity validation |
| `LogFileCodec` | Reader for one-time migration of legacy v1–v4 images |

The index is derived state. Each segment uses an `int[]` offset and `long[]` term
array, enlarged geometrically and rebuilt by sequential startup scan. Approximate
occupied primitive storage is 12 bytes per indexed entry, excluding spare array
capacity and segment objects. Entry payloads are not retained in the index.
`LogSegment` opens and closes a `FileChannel` per operation; idle replicas retain
no segment descriptor. Writes for one batch use one channel/force per touched
segment. Batches are sliced at 32 records and by segment bytes. The default
segment limit is 16 MiB, configurable from 64 KiB to 1 GiB. One oversized legal
record may cross the byte threshold; a record payload is bounded to 32 KiB.
There is no physical preallocation, so reserved space is zero. Logical length
is the last validated record end, bounded by durable metadata.

## File layout and binary format

The replica directory contains `log.meta`, optional migration source `log.data`,
and `segments/%020d.log` named by the first entry index. Numbers are decimal,
fixed width, and deterministic. All integers are big endian.

| Structure | Fields in byte order | Bytes |
| --- | --- | ---: |
| Segment header | magic `HRSG` (4), version 1 (4), base index (8), CRC32C (4) | 20 |
| Record | magic `HRRC` (4), version 1 (4), index (8), term (8), kind (1), payload length (4), payload (0–32768), CRC32C (4) | 33 + payload |
| `log.meta` | magic `HRMD` (4), version 1 (4), boundary index (8), boundary term (8), last index (8), commit index (8), CRC32C (4) | 44 |

Kind codes are 1 = DATA, 2 = NO_OP, 3 = CONFIGURATION. CRC32C covers every
preceding byte in its own structure. Unknown version/kind, invalid length,
index or term discontinuity, checksum failure, missing declared record,
segment gap/overlap, or invalid commit bounds fail with `CORRUPT_LOG`; startup
does not skip an authoritative damaged record. `LogEntry` remains the only
payload object exposed outside Storage. The legacy image has its old CRC32
reader solely for migration.

## Write and crash model

```text
Consensus / Replication
  -> shared ReplicaStorage executor (one accepted I/O per Replica)
  -> bounded record batch -> active LogSegment sequential FileChannel writes
  -> force touched segment(s)
  -> atomically replace and force log.meta, then force its directory
  -> completion on Replica owner -> follower ACK / leader local progress
```

OS page-cache writes do not constitute completion. A new segment's header and
directory entry are forced before its records can be published. `log.meta` is
the publication bound: complete or partial records beyond `lastIndex` were not
accepted and are trimmed on recovery. A referenced record with a partial header,
partial payload, or checksum error fails closed because it may have been
acknowledged. If metadata replacement is interrupted, the atomic old metadata
remains authoritative; a `.tmp` file is ignored. This model relies on Java
`FileChannel.force`, same-filesystem atomic rename, and a filesystem that
supports forcing the parent directory, as the existing atomic storage does.

`commitIndex` is a separate, explicit metadata field and can only advance in
normal operation. Durable append does not imply commit. `commit(index)` changes
only the 44-byte metadata image, never historical segment payloads. Suffix
replacement publishes the lower last index first, then trims/deletes the old
tail, forces replacement records, then atomically publishes the new last index
and any higher commit index in one metadata image. The lower-last-index fence
must remain durable before destructive tail cleanup. A crash between these boundaries may leave
less uncommitted tail, which Raft replication can restore; it never exposes a
discarded record as committed. A failed mutation poisons the live adapter and
requires reopening it through recovery.

A Leader append can publish an already eligible older commit in the same
v1 image as the new tail. After forcing all touched segments, the worker
samples the operation-local commit supplier once. The sampled index must
lie between the old durable commit and the old durable last index, inclusive.
The new batch cannot qualify itself. An invalid sample, failed force or
publication error poisons the adapter. Reopen uses the authoritative image
as above. If the old image survives, recovery discards any orphan suffix.
If the new image survives, recovery replays only through its commit index.
A later advance still needs its own durable publication.

Snapshot capture first durably publishes the Snapshot through Snapshot storage.
`compactPrefix` then publishes `(boundaryIndex, boundaryTerm)` in `log.meta`
before deleting whole obsolete segments. A partial first retained segment stays
on disk until it becomes wholly obsolete. Snapshot installation retains the
suffix only when the local term matches at its boundary; conflicting committed
history is rejected. Deletion failure cannot undo the logical boundary and is
retried by recovery. Suffix truncation similarly publishes the upper bound
before physical tail cleanup.

## Recovery and migration

```text
discover deterministic segments -> validate headers and every published record
  -> rebuild primitive indexes -> validate continuity and term/boundary
  -> trim unpublished active tail and delete orphan/obsolete segments
  -> expose durable commit metadata -> ReplicaRecovery replays committed entries
```

Recovery scans the retained segment bytes sequentially and validates a single
record buffer at a time. It does not deserialize the whole log into a list.
Only unpublished tail bytes are truncated; healthy files are read, not rewritten.
The durable snapshot boundary survives deletion of older segments. An orphan
created during rotation is removed when its base exceeds durable `lastIndex`.

If `log.meta` is absent and a legacy `log.data` exists, the old v1–v4 image is
validated, copied into segments, forced, and the new metadata is published last.
The legacy image remains as a retry source if migration crashes before metadata
publication; incomplete new segments are reset on retry. Once `log.meta` exists,
the segmented format wins and the old image is ignored. Segment files without
either metadata or a legacy image fail explicitly.

## Read and thread ownership

`term(index)` uses the primitive index. A cache-miss range read opens one channel and
performs one positional read per touched segment. Leader batch payload reads and follower
conflict comparisons run on the existing shared storage executor, with request
construction/ACK on the Replica owner. A lightweight heartbeat needs only
indexed terms and can be sent while a batch read is pending. Membership rescans
after durable mutation and installed Snapshot baseline scans likewise run on
the storage executor. Startup replay and StateMachine apply read records outside
the protocol owner. One in-flight `ReplicaStorage` operation per Replica supplies
I/O backpressure; a deduplicated peer send queue is bounded to 1024 peers and
owns no worker. No per-Group executor is introduced. User-requested
`entries(from,to)` materializes only that requested range.

### Bounded recent-entry retrieval (2026-10-31 candidate)

`FileLogStorage` owns one package-private `RecentLogEntries` per replica directory.
It retains at most 256 immutable entry identities and 1 MiB of payload, with FIFO
insertion eviction and oversized-entry bypass. Structural map memory is bounded
by the entry count; 1 MiB is a payload budget, not an exact retained-heap claim.
Aggregate retained payload is bounded by 1 MiB times open replica owners. No
buffer view, public setting, persistent format or worker is introduced.

Successfully durable append/replacement and validated cold reads may populate
this derived working set. Only retained committed entries can bypass the long
FileLogStorage mutation monitor: readers validate the same volatile metadata
object before and after lookup and check poisoning. Committed identities cannot
be replaced by suffix truncation. Uncommitted reads, misses, partial range hits
and metadata transitions retain the original serialized path. Range cache access
returns a complete immutable result, never a partial prefix.

The separate cache monitor performs bounded memory operations only. The sole
nested lock order is FileLogStorage to cache; misses release cache before
acquiring FileLogStorage. Mutations preserve every existing force and metadata
publication boundary. Suffix truncation invalidates removed indices before reuse;
compaction invalidates the prefix; snapshot installation conservatively clears
all derived identities. Every cache read obeys the poisoned-owner guard.

`LogEntry` keeps defensive payload ownership. Cold reads still validate CRC and
identity. A cache hit reuses a previously durable/validated immutable value; it
does not re-read media to detect subsequent bit rot. Startup recovery always scans
authoritative storage and starts with an empty cache, so corruption cannot be
hidden by a surviving cache across reopen. This is not a replacement for media
scrubbing. No cache state authorizes ACK, commit or client success. Group shutdown
stops/drains runtime users as before; the cache has no asynchronous work or handle
to close, and dropping its storage owner releases its references. A retained old
storage reference remains individually bounded until released.

This section records the candidate's safety/ownership contract. Performance
retention is decided by the staged evidence in
[Normal Write Optimization](../../engineering/Normal-Write-Optimization-2026-10-31.md).

The design uses a Port/Adapter (`LogStorage`/`FileLogStorage`), a codec for wire
format ownership, and cohesive segment/catalog value owners. A separate WAL
manager, async durability mode, preallocation pool, or mmap strategy has no
present safety or correctness need.

## 2026-10-25 runtime batch integration

The ordinary Leader inbox now supplies the existing list append port with a real
bounded storage batch. Followers retain list suffix replacement. The normal
same-segment batch has one data force and one metadata/parent-directory publication.
An older eligible commit can share the metadata image as described above.
A separate commit update still requires its own metadata and directory forces.
Header creation/rotation, truncation and snapshot publication add their documented
operations. No data, metadata or directory force has been removed or made optional.

Within a segment, the writer validates the complete batch before I/O and packs
whole v1 records in an operation-local buffer of at most 64 KiB. Each checksum
starts at its own record boundary. All chunks share the data force. The
adapter must consume each complete chunk or publication fails. No new offset
becomes readable before the data force succeeds.

`LogIoObserver.ForceTarget` distinguishes DATA, METADATA and DIRECTORY. Creation,
rotation, append entry/byte histograms and queued/in-flight logical byte high-water
marks are separately observable per node. Observer failures cannot alter durability.
The internal `DurableFileIo` adapter allows deterministic partial-write/force failure
injection; public FileLogStorage construction always uses the synchronous system
adapter. No on-disk version or old-format recovery rule changes in this task.

Storage remains Group-local. One I/O worker serving multiple Group files does not
make their fsync a shared operation. The current owning design above explicitly
retains this format and identifies no current shared-WAL manager requirement.
A cross-Group WAL is not delivered by this integration; it would require a separate
Group-tagged format, shared recovery/reclamation and failure-domain design. Multi-Group
benchmarks measure aggregate scheduling over independent durable files.
