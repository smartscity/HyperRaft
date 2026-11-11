# Write-pipeline storage redesign

> Follow-up: validation and Actions Benchmark are now authorized. See
> [current validation evidence](Write-Pipeline-Validation-2026-11-11.md).
> The source-only status below records the preceding implementation checkpoint.

Date: 2026-11-11 (Asia/Singapore).

## Authorization and status

The user authorized implementing the proposed write-pipeline changes and explicitly
deferred **all verification and Benchmark execution**. This change is
`IMPLEMENTED_UNVERIFIED` when the code is delivered. Build, tests, lint, performance,
crash injection, architecture verification and acceptance are `NOT_RUN`. No commit,
push, migration of a user's existing data directory, or release is part of this work.

`DESIGN_CHANGE_REQUIRED`: the frozen v1 metadata representation changes to a v2
format guard plus a bounded metadata journal. The current implementation request
authorizes this proposed storage redesign; it does not establish correctness or
performance acceptance. The owning schema is
[Segmented Log Format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).
The log record format, election metadata, wire messages, synchronous durability,
and durable-commit-before-Apply contract remain unchanged. Old binaries cannot
open an upgraded replica. **Binary rollback requires an offline conversion tool,
which is not implemented; copying an old log.meta is unsafe.**

## Object model and responsibilities

| Object | Ownership and invariant |
| --- | --- |
| `FileLogStorage` | Serializes Group-local log mutations and publishes in-memory metadata only after durable storage succeeds; owns facade lifecycle. |
| `DurableLogMetadata` | Validated immutable boundary/last/commit values and legacy v1 codec. |
| `LogMetadataJournal` | Owns v2 identity, current sequence, retained journal descriptor, recovery, bounded checkpoint, and durable metadata publication. |
| `LogMetadataJournalCodec` | Owns guard/header/record versions, fixed lengths and CRC validation. |
| `ActiveSegmentWriter` | Owns at most one retained segment write channel; releases it on rotation/destructive cleanup/close. |
| `SegmentCatalog` | Owns segment selection/indexes and delegates retained write I/O to its writer. |

All mutation and close calls are serialized by FileLogStorage and run outside the
protocol owner. No new threads, executors, unbounded queues or cross-Group WAL are
introduced. Read channels remain short-lived positional channels. One open replica
retains at most a journal channel and an active data writer. Server must drain all
users before `LogStorage.close()`; default close is a no-op for existing adapters.
FileLogStorage close is idempotent, rejects subsequent use, closes both resources
even when one close fails, and reports an unchecked storage failure. Failed
construction closes resources before propagating the original error.

## Pattern opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| Filesystem persistence behind synchronous port | Adapter | Reuse LogStorage/FileLogStorage. |
| Related metadata sequence/channel/checkpoint state | Cohesive persistence owner | New LogMetadataJournal; do not add these fields to FileLogStorage. |
| Guard/header/record structural integrity | Value Object / codec | Separate immutable metadata and encoding from journal lifecycle. |
| Open/failed/closed facade | State | One explicit enum replaces independent lifecycle booleans. |
| Repeated channel ownership | Resource owner | ActiveSegmentWriter controls bind/release; no pool or per-segment permanent handle. |
| Alternative durability algorithms | Strategy | Not introduced: there is one synchronous algorithm, no unsafe sync flag. |
| Generic persistence framework | Template/Factory | Rejected: no real additional variation or complex assembly exists. |

## Persistence and recovery decisions

Ordinary append forces all new data records, appends one complete metadata record
to the journal, and forces that file before exposing new indexes. Ordinary commit
appends/forces metadata without rewriting payloads. No ordinary journal append
renames a file or forces its directory. At the bounded journal record limit, the
already-durable current metadata becomes a new journal checkpoint: close the old
descriptor, force a temporary checkpoint, atomically replace the journal, force
the directory, then reopen. Only after that succeeds may the requested new record
be appended. This costs extra operations at a bounded interval instead of per batch.

The v2 log.meta guard is published only after a matching journal checkpoint and
its directory entry are durable. It has a different version and length from v1,
so the old reader rejects before segment recovery can trim acknowledged records.
Before guard publication, the original v1 log.meta or legacy log.data remains the
authority. A retry may replace an orphan migration journal only after recovering
the old authoritative bounds. After publication, a missing or mismatched journal
fails closed; the original guard snapshot is not a recovery fallback.

Each journal record is a complete metadata snapshot with sequence and CRC32C.
Recovery requires exact sequential numbering and nondecreasing boundary/commit
progress; lastIndex may shrink only above committed progress. Complete malformed
records fail closed, including a complete invalid final record. Only a short final
record can be discarded as an interrupted append. A missing/corrupt checkpoint is
never ignored. An I/O exception poisons the live facade; callers cannot retry on
the same instance. A failed force may leave a complete record, which recovery can
conservatively retain; the caller did not receive success and existing uncertain
outcome semantics apply. This assumes force-confirmed data is not later lost by
the filesystem/device, as the prior format did.

Suffix truncation still durably publishes the reduced accepted boundary before
deleting/truncating records. Snapshot compaction still publishes its durable
boundary before removal. A checkpoint replacement has either the old journal or
the new complete checkpoint after crash; no metadata update begins against the
replacement until directory force completes. Journal data/record force errors,
checkpoint errors and descriptor release errors propagate and poison storage.

## Verification deferred by request

Planned test cases cover v1/v2 migration and downgrade rejection; bounded journal
rotation; interrupted tail vs complete corruption; force failures before/after
publication; suffix replacement; snapshot cleanup; concurrent committed reads;
descriptor lifecycle; and retained observer classifications. Tests may be authored
but are not run. No measured latency or throughput benefit is claimed.

Implementation inventory: `LogMetadataJournal`, `LogMetadataJournalCodec` and
`ActiveSegmentWriter` are new owners. FileLogStorage composes them and supplies
explicit OPEN/FAILED/CLOSED lifetime; SegmentCatalog delegates active writes.
`LogMetadataJournalTest` contains authored migration, corruption, force-failure,
checkpoint and descriptor-lifetime scenarios. Existing batch durability and
separate-process crash tests now target the journal publication boundaries;
their execution remains NOT_RUN. Structural tests expect the actual two-force
ordinary append (data then journal) and one-force commit, without dropping the
underlying data/commit durability requirement. Architecture and pattern review
are deferred with the other verification; this inventory is not a PASS claim.
