# Ordered write pipeline

## Scope and pre-change review

Baseline `fd9fd88` contains the runtime measured as `bbf1c5b`. The
[previous trace](../benchmark/analysis/2026-12-13-write-smoke/final-report.en.md)
showed overlap between other storage operations and the wait to dispatch
commit. Overlap cannot predict speedup. Keep the frozen v1 durable publication,
recovery, current-term quorum, Apply, typed outcome and bounded-resource contracts.

A structural screen covered all 664 tracked production Java files, followed by
manual review of the affected ownership paths. These priorities refer to the
write pipeline. A pattern match alone does not establish a defect.

| Priority | Constitution categories | Finding or guard |
| --- | --- | --- |
| P0 | B, G, K, M | Never reuse an index after sending an entry, credit an early ACK, or abandon a receipt during stop, enqueue rejection or failed persistence. Keep one owner for quorum and durable progress. |
| P1 | A, C, D, E, N, O | The generic storage busy flag blocks ordinary admission during a monotone commit. Keep operation semantics with storage, bind an immutable batch on the dispatcher and bound lookahead to one batch. |
| P1 | F, H, L | Keep assembly in ReplicaAssembler and disk work in Storage. Core and Consensus had no screened infrastructure imports. Keep typed failures. |
| P2 | I, J, P | Reuse observations. Avoid repeated cache probes for an empty suffix, new diagnostics state or per-Group workers. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
| --- | --- | --- |
| Storage permission | State / policy | Classify the existing pending operation rather than accumulating flags. Only a Leader commit covering the durable tail can admit a successor. |
| Request lifetime | Value object / command | A bounded append reservation binds contiguous entries and retains all receipt and byte-credit responsibilities until handoff or failure. |
| Owner handoff | Pipeline / observer | The dispatcher can send one reservation to eligible peers during commit. The predecessor must publish successfully before the worker may append it. Reuse the existing completion signal. |
| Assembly and storage | Factory / adapter / facade | Keep existing assembly, synchronous storage port and logging adapter. No additional factory family, facade or builder. |
| Eligibility and lifecycle | Specification / strategy / chain | Centralize eligibility. There is one ordering policy. No configurable modes, handler chain, template hierarchy, composite or decorator needed. |

## Acceptance

Preserve one storage mutation at a time. Reject over-capacity work. Do not
bypass queued peer or control work to reserve a batch. A reservation cannot
move the durable tail or resolve an append receipt. On storage failure or stop,
reject the reservation. A staged remote ACK may be retained only within its
leadership session and cannot count until local durability. Apply still runs
on the existing State stripe after durable commit. Test these boundaries with
a held storage executor and real storage reopen. Compare identical workloads
against the baseline and JRaft with separate diagnostic samples. Record
regressions and limits alongside gains.

## Sharing publication of an older commit

The trace also showed an ACK arriving after the following append started.
Precomputing the old commit at submission would miss that case. An optional
Storage capability (Port / Adapter) allows a single non-blocking sample after
data force and before building the metadata image. A fixed argument to
`replaceSuffix` cannot cover a decision made during data force. Keep the
ordinary `LogStorage` SPI intact. Adapters without the capability continue
to receive separate append and commit operations.

The dispatcher's per-append prefix object supplies a monotonic position already
qualified by the existing quorum algorithm, at most the **previous** durable
tail. The worker reads a single value and never the election, peer progress,
membership or mutable protocol collections. Both publication bounds are checked
again by Storage. The callback is valid only for this one append. A late ACK
uses the existing completion recheck and standalone commit. On failure do not
notify Apply or issue a receipt. In both cases publish the same v1 metadata
after data force, atomic replacement and directory force. A combined publication
does not commit the entries being appended. Recovery uses the existing metadata
boundary and never promotes orphan bytes. No independent data file or writer
is introduced.

## Full successor at the completion boundary

The first paired trial regressed in throughput. Its diagnostic run sent three
successors early but shared zero of five commit publications. When a quorum
already exists at append completion, starting a separate commit first loses
the opportunity to combine it with an already full successor.

Use the same dispatcher-owned admission policy at both boundaries. A single
specification checks for waiting control work, snapshot installation and cold
peer work. The inbox arbitrates against peer and control arrivals under its
existing lock. Replication alone promotes ACKs and checks the current term.
Only when it qualifies the entire previous tail may the dispatcher seed the
next publication window. Transfer at most one full batch, never wait to fill
it, and fall back to a separate commit if no successor reaches storage.
Keep the unsubmitted reservation and an active append mutually exclusive.
Test reopen before the owner callback, partial batches and rejected successors.

## Batch size and receipt order

The second trial repeated batches of 2, 32 and 30 in a separate trace.
It reduced metadata publications but increased data forces in both timed
runs. The third trial limited sampling during an ordinary append to a successor
at the configured entry limit. Both timed cases lost throughput and mean
latency against their own controls. Reject that restriction. A partial append
which has already started can carry a late decision for the prior prefix.
Only speculative handoff requires a full successor, including batches sealed
by byte or queue capacity. Preserve the configured deadline and zero wait.

Keep the previous local receipt ahead of any synchronous rejection of its
successor. For a combined handoff, check the expected terms before transferring
the batch. A mismatch stays in the inbox for ordinary dispatch. The dispatcher
owns synchronous admission failures until storage accepts the batch and can
therefore settle the predecessor first. Avoid retaining it in the next worker.

## Architecture and pattern review

* `LeaderAppendFlow` owns at most one staged reservation. `LeaderAppendBatch`
  holds its immutable entry list and receipt bindings. The caller releases
  pending bytes on rejection before worker acceptance. The worker releases
  them on exit after acceptance. A sent entry can survive a local stop, so
  failure preserves uncertainty. No automatic retry is added.
* `LeaderWriteAdmission` and `LeaderAppendOpportunity` are specifications.
  The inbox still owns producer arbitration. It can decline a speculative
  transfer without consuming queued credits. The ordinary dispatcher keeps
  its fairness policy. No new queue, timer, executor, thread or Group service
  exists. An external callback must still avoid blocking the dispatcher.
* `LeaderReplicationFlow` owns the quorum decision. `ReplicaStorage` classifies
  the one operation in flight. `AppendCommitWindow` transfers a single old
  prefix, bounded by the durable tail at handoff. The worker never reads
  Raft progress. The Server decorator implements the optional port and
  continues to count physical work through the existing observations.
* The agent owns lifecycle serialization. A second lock on the public facade
  could invert the order when a receipt callback stopped the replica. Removing
  it leaves the same agent lock around start, dispatch and shutdown. The
  combined handoff orders synchronous rejection behind the prior receipt.
  There is no new global ordering guarantee for all callbacks during shutdown.
* Existing composition in `ReplicaAssembler` is sufficient. A separate
  state hierarchy would duplicate the small closed set of storage permissions.
  No change to Core, Consensus, membership rules, wire framing, file layout,
  existing configuration signatures or required storage methods was necessary.

## Adoption decision

The final candidate regressed on pooled empty-history throughput and mean.
Keep early reservation and shared publication behind an explicit
[startup experiment](../03-Configuration/02-Cluster-And-Node.md#ordered-write-experiment).
Resolve the optional port once in `ReplicaStorage` at assembly. An absent
port or disabled setting selects ordinary scheduling, even with a larger
replication window. Do not consult process settings during dispatch or I/O.
Keep the receipt fixes and bounded scheduling in the default path. Check both
modes with a controlled executor and verify the persisted bounds on reopen.

| Evidence | English | 简体中文 |
| --- | --- | --- |
| Final default scheduling with corrected verification | [Comparison](../benchmark/analysis/2026-12-13-ordered-write-default/final-report.en.md) | [默认路径](../benchmark/analysis/2026-12-13-ordered-write-default/final-report.zh-CN.md) |
| First default attempt, excluded | [Invalid sample](../benchmark/analysis/2026-12-13-ordered-write-default-failed/appendix.en.md) | [无效样本](../benchmark/analysis/2026-12-13-ordered-write-default-failed/appendix.zh-CN.md) |
| Candidate before opt-in, with separate preloaded case | [Candidate](../benchmark/analysis/2026-12-13-ordered-write-pipeline/final-report.en.md) | [实验版](../benchmark/analysis/2026-12-13-ordered-write-pipeline/final-report.zh-CN.md) |
| Rejected count restriction | [Third trial](../benchmark/analysis/2026-12-13-ordered-write-full-only/final-report.en.md) | [第三次试验](../benchmark/analysis/2026-12-13-ordered-write-full-only/final-report.zh-CN.md) |
| Full successor at completion | [Second trial](../benchmark/analysis/2026-12-13-ordered-write-combined/final-report.en.md) | [第二次试验](../benchmark/analysis/2026-12-13-ordered-write-combined/final-report.zh-CN.md) |
| Early reservation and in-flight sampling | [First trial](../benchmark/analysis/2026-12-13-ordered-write-trial/final-report.en.md) | [第一次试验](../benchmark/analysis/2026-12-13-ordered-write-trial/final-report.zh-CN.md) |

Only the first row used the final driver and runtime together. The final
opt-in path received fixed-work correctness coverage. Its timing, the final
default with preloaded history and the full paired comparison are **NOT RUN**.
The [performance acceptance criteria](Write-Path-Correctness-2026-12-13.md#performance-acceptance)
remain unmet.

## Fixed-work agreement check

The first default attempt returned 1,024 successes but failed full history
validation. Preserve it as INVALID. Before validation, both followers reported
960 applied commands and the Leader reported 1,024. The original failure
did not capture the mismatched field or replica. These observations cannot
prove its unique cause.

The HyperRaft benchmark adapter reread replica zero for each comparison.
If that replica caught up while the verifier walked the list, a lagging
second replica could match its old state and the Leader could match its
new state in the same pass. Keep a single immutable Leader snapshot for
each comparison pass. The fleet already owns the Leader binding. Add a
deterministic interleaving test, preserve the deadline, per-intent history
and result checks, and report per-replica counts on a mismatch. Leave the
timed driver, durability, success boundary and JRaft path unchanged.

## Rebalance business-state check

The first full run observed a zero counter on a newly hosted replica just
after plan completion. The test had no sample of the destination's applied
index at that instant. The planner checks stable placement and uses replicated
progress during admission. Application runs on a separate stripe. Test both
the in-process and TLS paths against the destination's own applied index
at the exact original write boundary, using the existing bounded cluster
wait. Then assert both the value and the exact command history immediately.
Retain the membership, plan, restart and cleanup assertions. No change to
the Rebalance completion contract or the production Apply implementation.

The local append receipt alone cannot identify what survived a term change.
A shared test fixture first establishes a Leader read barrier, submits one
command, then checks the exact term, index, kind and payload at the applied
position and the source counter history before capture. It never retries
an uncertain write. Capture the destination Apply view at plan completion
for diagnostics. Neither a delayed Apply nor a displaced seed can be inferred
from the original failure alone.

## Final verification

* Production, build and benchmark inputs matched SHA-256
  `959d9201f6c486833a6b000eac210321d9808bfda123a01cd14b93a3a3228721`.
  The [default manifest](../benchmark/analysis/2026-12-13-ordered-write-default/evidence/run.json)
  lists the input selection, common harness, runtime JARs and run order.
* The moving-reference regression failed under the old comparison and passed
  after fixing the reference. The first clean build had one migration failure.
  With the source and destination checks above, three independent plan runs
  and one TLS process run passed. The subsequent clean build also passed both
  migration cases. Both destination samples showed applied index 12 for the
  original write at index 2 and a counter of 7. The first failure's cause
  remains unconfirmed.
* Java 21 completed the following clean build in 30 min 33 s. The XML contained
  839 JUnit entries, 835 passed, 4 skipped by the default task, zero failures
  or errors. All 201 integration cases and all 6 opt-in diagnostic cases passed.
  The Python runner suite passed 92 tests. The [gate inventory](../testing/gate-results.md)
  passed 131 active and 22 architecture gates with no missing tests.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=3 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

## Further storage work requiring a compatibility decision

**DESIGN_CHANGE_REQUIRED for a new on-disk format.** This proposal remains
unimplemented. [Freeze C-04](v1.0-Architecture-Freeze-Review.md) protects the
existing recovery contract. A normal v1 batch must still force the records,
force the replacement metadata, atomically rename it and force the directory.
The same file cannot simply be overwritten in place. A crash must leave a
validated old or new boundary. Fewer physical publications need separate
measurements and do not guarantee latency parity.

One candidate is a versioned, append-only publication record in the segment.
An ordinary batch would write its records plus a checksummed end marker that
binds the segment generation, contiguous index range and already qualified
commit to the data. Force the complete unit before acknowledging durability.
A commit with no following append needs its own durable marker. Rotation,
conflict replacement, snapshots and compaction still require independently
durable generation changes. Never infer commitment from a valid data suffix.

Before implementation, review torn writes, corruption versus a provably
incomplete terminal record, snapshot baselines, truncation and stale segments.
Require explicit version negotiation on open. Keep v1 readable. Migrate from
a validated, quiescent v1 image into a distinct generation, validate replay
and force all referenced files before publishing generation selection. An old
binary must refuse the upgraded directory. Downgrade needs a verified export
of current state. Reopening an obsolete copy could discard confirmed writes.

Acceptance would inject failures at every write, force, rotation, generation
switch and directory publication, reopen the resulting files and compare the
acknowledged prefix and applied business state. Repeat across Leader loss,
follower catch-up, conflict truncation, membership change, snapshot restore
and interrupted upgrades. Require the same success and durability boundaries,
then compare both histories with the full effective-window matrix. This
proposal requires separate approval before changing the persistence contract.
