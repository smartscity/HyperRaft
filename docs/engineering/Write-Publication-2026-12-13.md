# Write publication and safe directory handoff

## Scope and compatibility

Baseline `6ae4606` has a reproducible old-writer race and a single serial
storage slot. The [previous study](Ordered-Write-Pipeline-2026-12-13.md)
found that speculative admission alone could cause smaller batches. Preserve
the controlled comparison, use one build, and test storage separately.

The [C-04 review](v1.0-Architecture-Freeze-Review.md) keeps the supported
v1 and legacy opening and recovery paths. The optimization request covers
an opt-in experiment on new, empty logs only. A distinct, versioned journal
can be created with `-Dhyperraft.experimental.journalV2=true`. Default creation
remains v1. Existing v1 and legacy logs stay on their supported paths even
with this option. No upgrade or automatic fallback from a journal. The
larger metadata file rejects a v1 reader. A marker in the segments directory
also prevents an absent metadata file from looking like a fresh group.
Existing-directory conversion, downgrade and any replacement of the v1
contract remain DESIGN_CHANGE_REQUIRED. No deployment or migration.

## Pre-change audit and ownership

The structural screen covered 669 tracked production Java files, with manual
review of the storage, replication, shutdown and verification paths. Core and
Consensus had no screened infrastructure imports. Counts are review leads.

| Priority | Categories | Decision |
| --- | --- | --- |
| P0 | B, G, K, M | Stop must close admission before callbacks. No stale writer can outlive drain. Preserve durable term, commit, quorum, receipt and Apply boundaries. |
| P1 | A, D, E, N, O | Move file assembly and publication ordering out of FileLogStorage. One layout owns the cold catalog and any bounded journal tail. One operation remains in flight per replica. |
| P1 | C, F, H, L | Keep logical bounds in DurableLogMetadata, physical codecs in Storage, corruption distinct from I/O failure, and disk selection in the opening factory. |
| P2 | I, J, P | Reuse the existing observation decorator. Count a combined force once. Add no consensus diagnostics, per-group workers or additional storage executors. |

## Pattern Opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| Cold storage and a bounded active suffix | Strategy, Factory, Template Method | Select a layout once on open. Reuse segment and record validation, rotation, destructive fences and explicit commit checks. |
| Operation state and memory | State, Value Object, Specification | The lifecycle owns stop and drain. A bounded suffix publishes immutable entry identities for memory-only term lookup. Descriptors validate publication bounds. |
| Existing interfaces | Adapter, Decorator, Observer | Retain LogStorage and physical observations. Keep the after-force supplier contract. Add an optional publication-time sampling operation for a combined journal. |
| More machinery | Abstract Factory, Builder, Chain, Command, Composite, Facade | No new family of objects, queued command, composite worker or public lifecycle. Current assembly and dispatcher already own these responsibilities. |

## Publication plan

The journal contains a checkpoint and bounded suffix. One ordinary batch
writes the records, commit boundary and publication descriptor to the same
file before a single force. Only then may a replica advance its local durable
position or a follower reply. A standalone commit is itself a durable frame.
A journal samples only a previously eligible prefix **before** the combined
force. If another ACK arrives during force, the dispatcher still rechecks it
on completion. The v1 sampling point stays after data force.

Checkpoint on capacity, suffix destruction or snapshot boundary change.
Write the complete suffix to the existing segment catalog, force each touched
segment, then atomically replace the journal checkpoint and force the directory.
Any extra segment bytes after an interrupted checkpoint are outside the old
checkpoint and are trimmed by its recovery. Always publish the truncation
fence before deleting or reusing positions. A lookup racing rollover sees
either the old immutable suffix identities or the newly built segment index.
Any failed mutation poisons the adapter. Never infer a lower published bound
from a torn descriptor, damaged body or missing file.

## Acceptance

Re-run the controlled stop and restart schedules in both modes. Exercise
recovery, corruption, interrupted writes and checkpoint replacement, commit
without a successor, conflict repair, snapshots, memory reads and V1 isolation.
Run a fresh Java 21 build, gate mapping, benchmark correctness and matched
short comparisons. Keep failed cases. The performance target remains the
[two-history mean and P99 test](Write-Path-Correctness-2026-12-13.md#performance-acceptance).

## Architecture and design pattern review

* [Replica drain](Replica-Drain-2026-12-13.md) closes the storage submission
  port and queues before callbacks can reenter stop. A fresh view of the
  terminal completion protects shared drain from cancellation.
* [Journal format](../05-Code-Level-Design/05-Storage/08-Publication-Journal.md)
  belongs to Storage. `LogOpening` is the layout factory. `LogLayout` is the
  strategy and owns the after-force template. `JournalTail` indexes a bounded
  immutable suffix. A destructive fence switches generations after copying
  the old suffix, so a term reader with the prior bounds can still use the
  segment catalog until cleanup. Public list inputs are frozen at admission.
* The default method on `PrefixCommitStorage` preserves existing adapters.
  The Server decorator forwards it. No new thread, pool, unbounded queue,
  transport schema, consensus dependency or user-visible success condition.
  The experimental option changes disk format **only for new replicas**.
  The v1 layout remains the supported default. No conversion or downgrade.
* The active journal holds at most 1 MiB of frames, 8,192 entries and 8,192
  frames. Its in-memory entries, array and temporary encoding buffers consume
  additional heap per active replica. Idle channels are closed. Checkpoint
  copies and segment rotation remain synchronous on the storage worker.
  Memory cost at high Group counts and checkpoint tail latency require
  separate measurements.

## Correctness evidence and limits

| Boundary | Verification |
| --- | --- |
| Publication | `JournalLayoutTest` counts one force for an ordinary append, a follower batch or an isolated commit, checks v1 selection, prior-prefix bounds and after-force sampling. |
| Recovery and truncation | `PublicationJournalTest` and `JournalFrameTest` exercise checksums, generation identity, frame boundaries, write failures and malformed progress. `JournalLayoutTest` covers rotation, oversized batches, conflict repair, compaction, snapshots and short segment or metadata writes. |
| Process death | `JournalCrashTest` kills independent JVMs at eight publication, checkpoint and truncation boundaries. Each case reopens and compares entries, extends the surviving history and reopens again. |
| Business output | `NormalMatrixTest` checks 128 transfers on three replicas for ordered v1, ordinary v2 and ordered v2. The short comparison separately checks result values, acknowledged history and replica agreement. |
| Offline recovery | `JournalRecoveryAcceptanceTest` checks the actual format on every voter. The Leader acknowledges 5 and 7, stops, and the next Leader reads 12 before adding 11 and 13. The former Leader catches up and replays all four commands to 36 on an isolated cold restart. |

Successful sync and directory barriers must be honored by the underlying
filesystem. Process death preserves the OS cache. Physical power loss,
whole-device rollback and storage corruption beyond the tested fault
model remain unverified. A torn descriptor can require operator repair.
Never discard a damaged journal or open a stale copy to regain availability.

## Performance decision

The [matched comparison](../benchmark/analysis/2026-12-13-publication-journal/final-report.en.md)
([中文](../benchmark/analysis/2026-12-13-publication-journal/final-report.zh-CN.md))
compares default v1, v2, v2 with ordered admission, and JRaft 1.4.1 at both
history sizes. All 16 timed cases passed business validation. Four separate
diagnostics correlated 128 requests each. The target of mean and P99 parity
was missed. Keep the journal opt-in. Keep ordered admission off by default.

At the empty-history write owner, the journal reduced combined force counts
from 330 to 130 across the two rounds. It still used 65 independent commit
forces. When ordered admission was enabled, these fell to 52 but data forces
rose from 65 to 75. In that separate diagnostic trace the ACK for index 2
arrived after the write through 34 had begun. That new frame could no longer
carry the decision. The commit through 66 did share the next publication
through 98. The next append held only index 99. Do not infer that every
timed request followed this instrumented schedule.

At the next comparison, measure batch size and ACK arrival relative to
publication, including checkpoint crossings. Test whether already available
current-term ACKs can be consumed before reserving a successor. Reject any
change that bypasses prior control or higher-term messages, delays a qualified
commit for future traffic or trades tail latency for throughput. Formal
capacity, sustained and multi-machine comparison remain NOT RUN.

## Final verification

Java 21, source fingerprint `db9e69e0bd02`. The clean build completed in
35 min 24 s. Of 879 JUnit entries, 875 passed, 4 were skipped in the default
task, and none failed. All 202 integration tests and all six separately
enabled diagnostic cases passed. All 92 Python runner tests passed.
The [gate report](../testing/gate-results.md) maps 131 active and 22
architecture gates with zero missing tests.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=3 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```
