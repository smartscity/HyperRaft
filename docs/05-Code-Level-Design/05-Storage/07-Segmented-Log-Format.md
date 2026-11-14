# Segmented Raft Log: Format and Durability Source of Truth

This document owns the current source implementation's format and crash ordering.
The journal was introduced under the
[2026-11-11 design and authorization](../../engineering/Write-Pipeline-Storage-2026-11-11.md).
Current validation and remaining gates are tracked in the
[five-stage revision](../../engineering/Write-Pipeline-Five-Stages-2026-11-12.md).
The synchronous `LogStorage` port remains Group-local. Runtime supplies shared
storage workers; there is no per-Group worker or cross-Group WAL.

## Owners and resource lifetime

`FileLogStorage` owns mutation order, bounds and lifecycle. `DurableLogMetadata`
is an immutable boundary value and v1 migration codec. `LogMetadataJournal` owns
metadata durability, sequence, checkpoint and one channel; its codec owns the
binary representations. `SegmentCatalog` owns discovery, rotation and indexes.
`ActiveSegmentWriter` owns one retained channel for the current segment, released
on rotation, destructive cleanup or close. Reads retain short-lived positional
channels. `LogRecordCodec` owns data integrity; `LogFileCodec` only reads legacy
v1-v4 whole-log images. FileLogStorage.close is idempotent and must follow draining
Runtime and State users. Existing LogStorage adapters inherit no-op close.

Each segment uses primitive offset/term arrays (about 12 bytes per indexed entry,
plus capacity and object overhead), rebuilt on recovery. Payloads are separate.
The default segment limit remains 16 MiB, configurable from 64 KiB to 1 GiB;
records are bounded to 32 KiB payload, batches at most 32 records. There is no
preallocation. One replica retains at most two write descriptors (data/journal),
independent of historical segment count. Any mutation I/O failure poisons the
facade until close/recovery.

## Bounded batch encoding (2026-11-14)

The compatible C1 write path uses `LogWriteBuffers`, a fixed heap-buffer pool.
Each Server's HostedLogs owns four 64 KiB buffers prepared during assembly; all
static and dynamic Group logs borrow that same pool. Old FileLogStorage
constructors own a separate one-slot pool. The immutable FileLogStorageOptions
constructor borrows its supplied pool, which Group close or failed assembly must
never close. There is no worker, per-Group maximum-batch buffer or unbounded
fallback allocation in this mechanism.

An acquire counts as outstanding before it waits for capacity and remains counted
through lease return. Pool close succeeds only with no waiters or leases; early
close throws without changing the pool state. Interrupting an acquire restores
interruption and fails explicitly. Waiting occurs only on the synchronous
storage/recovery caller. The pool monitor never covers disk I/O.

Each existing physical segment batch is completely validated before writing.
The writer borrows one buffer, encodes original records consecutively, and writes
full chunks as needed. Every record fits within 64 KiB; a 32-entry batch may need
multiple chunks. Partial writes must finish, and zero progress fails explicitly.
The buffer is returned after the last synchronous write, including failure paths,
before the existing one DATA force. Only successful force advances segment indexes;
the later metadata force still controls durable publication. Rotation, batching,
CRC, byte order, record bytes and the number/order of forces are unchanged.

LogRecordCodec owns offset-aware target encoding. Each metadata journal reuses
one private 52-byte update scratch buffer; immutable Cursor and DurableLogMetadata
publication still occurs only after journal force. Guard and checkpoint formats
and their 4096-record rollover remain unchanged.

## Files and versions

All integers are big endian. CRC32C covers all preceding bytes in its structure.
The replica contains `log.meta`, `log.meta.journal`, `segments/%020d.log`, and
possibly old `log.data`. Temporary replacement files are not authoritative.

| Structure | Fields in byte order | Bytes |
| --- | --- | ---: |
| Data segment header | HRSG magic, version 1, baseIndex long, CRC32C | 20 |
| Data record | HRRC magic, version 1, index long, term long, kind byte, payload length int, payload, CRC32C | 33 + payload |
| Old log.meta | HRMD magic, version 1, boundaryIndex/term/last/commit longs, CRC32C | 44 |
| New log.meta guard | HRMD magic, version 2, UUID two longs, migration boundaryIndex/term/last/commit longs, CRC32C | 60 |
| Journal checkpoint header | HRMJ magic, version 1, UUID two longs, sequence long, boundaryIndex/term/last/commit longs, CRC32C | 68 |
| Journal metadata record | HRMU magic, version 1, sequence long, boundaryIndex/term/last/commit longs, CRC32C | 52 |

Kind codes stay DATA=1, NO_OP=2, CONFIGURATION=3. The guard is immutable after
migration. Its metadata is the migration baseline, not a fallback when the journal
is corrupt or missing. Journal UUID must equal the guard UUID. A checkpoint holds
the last durable sequence and complete metadata. Record sequence must increment
by one; boundary and commit cannot regress. Boundary term cannot change for the
same boundary. Every decoded metadata value validates boundary <= commit <= last.
A shrinking last index may discard only an uncommitted suffix.

The journal contains at most 4096 metadata records after its checkpoint (213060
bytes total). Before appending beyond that limit, the last force-confirmed state
is checkpointed via temporary-file force, atomic replacement and directory force.
The old descriptor is closed before replacement; a new descriptor is opened only
after directory force. Ordinary record updates write/force the existing journal;
there is no rename or directory force on that path. A checkpoint failure prevents
new updates and poisons the owner. Retained memory is constant size during scan.

## Write order and crash boundaries

```text
append:  write data -> force touched segments -> journal metadata record -> force journal -> publish durable indexes
commit:  journal metadata record -> force journal -> publish durable commit -> permit Apply
rotate:  force new segment header and directory before publishing any referenced records
checkpoint: close journal -> force temp checkpoint -> atomic replace -> force directory -> reopen
```

No page-cache write authorizes ACK or success. Journal force uses metadata=true,
so file growth is included. Complete records after an interrupted force may be
recovered; no success was delivered for that operation, preserving uncertain
outcome semantics. Only an incomplete trailing journal record is truncated and
forced. A complete invalid record, sequence gap, checksum failure, invalid header,
identity mismatch, missing journal, oversized journal or regressing committed
state fails closed. Recovery never skips a complete damaged record which might
have been acknowledged. This assumes force-confirmed bytes are retained by the
filesystem/device; later media corruption is not silently repaired.

Durable metadata bounds segment recovery: unpublished complete or partial data
beyond lastIndex is trimmed; missing/corrupt published data fails closed. Suffix
replacement first forces a reduced-last metadata fence, then trims the old tail,
forces replacement data and publishes the new last/commit record. Compaction or
snapshot installation publishes the boundary before obsolete segment deletion.
All existing term and committed-history validation stays in force.

### Append-only combined publication

When `replaceSuffix` keeps exactly the current durable last index, its truncate
step is a no-op: no reduced-last fence or destructive cleanup occurs. Replacement
data is forced before one ordinary journal record publishes both the new last
index and the supplied commit index. The metadata format is unchanged. Runtime
uses this path only for already-quorum-qualified commit targets no greater than
the pre-append durable last index. Newly accepted or newly written append bytes
cannot satisfy that qualification. The same failure poisoning and recovery rules
apply: before metadata publication the old complete prefix remains authoritative;
a complete valid published record may recover the whole new prefix, never a
partial logical batch. This combined call is not an asynchronous or no-sync mode.

## Recovery and migration

For v2, validate the guard, scan/validate the matching bounded journal, discard only
an incomplete final record, then recover segments using the resulting metadata.
Journal checkpoints atomically replace the previous file, so a crash sees the old
journal or the complete checkpoint. A stray temporary file never wins. The old
journal's last metadata and a new checkpoint encode the same durable state.

For v1, first validate old metadata and recover its referenced segments. Prepare
and force a new journal checkpoint with a new identity, then atomically publish the
v2 guard. A crash before guard publication leaves v1 authoritative; a retry replaces
the orphan journal using that v1 state. A legacy log.data image is first migrated
to v1 segments/metadata using the original publication order, then upgraded. New
empty replicas also publish a migration baseline before upgrading. Existing segment
files without any recognized authoritative metadata or legacy image fail closed.

Old v1 readers reject the v2 guard's length/version **before** scanning or trimming
segments. Direct binary rollback is unsupported after guard publication. An offline
converter would have to recover the journal and durably publish an exact v1 image;
that converter is not provided. Never restore an old metadata backup over v2 data.

## Read and thread ownership

Indexed term lookup remains memory-only. A cache-miss range read uses positional
I/O outside the protocol owner. Shared Runtime workers own blocking mutations and
cold replication reads. State/Recovery own business replay. Storage cannot grant
consensus quorum or publish business success. The bounded durable recent-entry
view below is distinct from any Runtime-owned not-yet-durable admission buffer.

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


## Observer semantics

`LogIoObserver` continues distinguishing DATA, METADATA and DIRECTORY force. An
ordinary same-segment append has one DATA force and one METADATA journal force;
a standalone commit has one METADATA force. Rotation, checkpoint, migration and
destructive cleanup have extra documented forces. Observer exceptions remain
non-authoritative. `DurableFileIo` remains the injection boundary; there is no
async/no-sync mode. The fewer directory forces are a changed persistence mechanism,
not removal of durable-publication requirements.
