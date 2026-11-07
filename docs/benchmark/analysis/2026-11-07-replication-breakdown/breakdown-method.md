# Breakdown method, ownership and experiment specification

This is offline reanalysis of [run 42376878427](https://github.com/smartscity/HyperRaft/actions/runs/42376878427),
measured source `0f960e471bb3db60445af70c0f5672224a79c46d`, production implementation
`7f284e7`. Revision before this refresh: `11017ae`. No new timed execution,
production/build changes or diagnostic-agent changes were made. Existing timing
boundaries are preserved. Hosted same-JVM evidence is not a dedicated-hardware SLA.

[Original evidence](../../evidence/2026-11-07-autonomous-storage/README.md),
[original raw manifest](../../evidence/2026-11-07-autonomous-storage/remote/manifest.json),
[original report](../2026-11-07-autonomous-storage/final-report.en.md).

## Responsibility and review

- `normal_path_breakdown.py` owns offline same-request correlation, identity and
  boundary checks. All per-sample maps are transient; no runtime state is added.
- `normal_path_report.py` owns bilingual presentation and writes to a new report
  directory. The previous report is immutable. It does not schedule benchmarks.
- Existing indexed-event, distribution and interval-intersection functions are
  reused. No new State/Strategy/Factory is needed: there is no runtime lifecycle,
  policy family or construction dependency to model. No production class grows.
- Architecture and design-pattern review: unchanged module direction, protocol
  ownership, queues, public API, persistent format and success/durability contract.

## Cohorts and exact checks

Twelve diagnostic samples: BASE, WIDE, CANDIDATE and JRaft W1, three rounds each,
2048 successful requests per round. Each variant has 6144 request observations;
all-follower statistics have 12288 request×follower observations per variant.
Pooling recomputes percentiles from original values; it never averages P99s.
Every request's positions 8/9/12 must equal its original request-stages.jsonl
boundaries. No request with a late marker is discarded. The 72-sample E2E tables
are inherited unchanged and are not mixed with this diagnostic population.

## Position 9

Common sequential partition: accepted→first send→first successful ACK→commit
dispatch. The observed order holds for this complete cohort; it is not asserted
as an invariant for every possible quorum or workload. HyperRaft local durability
has already been observed at its first ACK here, so its last part agrees with the
previous durability-and-ACK→dispatch interval. JRaft's last part is the entire
observed ACK→FSMCaller.onCommitted interval, not a pure BallotBox CPU measurement.

Pre-send is additionally intersected with [accepted, local-I/O start],
[local-I/O start, local-I/O end], and [local-I/O end, first-send]. If sending occurs
before local I/O completes, only the overlapping portion belongs to pre-send.
These chronological windows do not establish why sending waited. In particular,
JRaft's 0.756-ms local-I/O intersection is not its full 1.422-ms leader I/O cost.

## Position 8: peer identity and late send markers

[LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java)
records SENT **after** peers.replicate returns, and ACK after the session's
acknowledge call. [PeerReplicationProbe](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/PeerReplicationProbe.java)
records peer/term/request identity and the acknowledgement outcome. For every
leader WriteStage ACK, select the immediately preceding successful/deferred peer
ACK observation on the same owner thread, require identical matchIndex, and
reject absent or reused observations. Cumulative first-ACK coverage then selects
that actual peer per entry. This is not fastest-disk selection.

[FollowerAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/FollowerAppendFlow.java)
records FOLLOWER_RECEIVED at protocol handler entry, IO_BEGIN before validation
and replaceSuffix, DURABLE after replacement persistence, and ACK_SENT before
publishing the response. Per-node/index maps require unambiguous coverage. A
follower may receive before the leader's post-send marker. Intersect its ordered
internal milestones with [SENT, ACK], retaining all requests and counting such
cases: BASE 66/6144, WIDE 25/6144, CANDIDATE 7/6144. The intervals therefore are
observed-window components, not five independent transport service timers.

The global first send may target a different follower from the selected ACK
peer. 8A can include waiting until the actual winning peer is sent its batch.
8E includes response publication, transport, leader receive/queueing and owner
consumption; no existing marker separates these costs. The follower-completion
interval includes worker completion publication, owner collection and callback
work before ACK_SENT, not just scheduler delay.

Same-thread/node FORCE_DATA, FORCE_METADATA and FORCE_DIRECTORY spans wholly
inside the selected follower operation are intersected with its position-8
window. Overlapping force spans are rejected. Remaining time is labeled other
work/scheduling, never CPU. These are request-weighted overlaps with calls;
shared physical batches can contribute the same interval to several requests.
They are not aggregate disk utilization or one force per request.

[JraftStageAgent](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/JraftStageAgent.java)
and [AccountStageTrace](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/AccountStageTrace.java)
record SEND/ACK with leader identity and index range, but omit destination/source
peer. Follower ACCEPT and IO are observable by node/request/index. Thus the
selected JRaft ACK path cannot be reconstructed safely. Both followers are
reported instead as a separate complete population. ACCEPT is LogManager entry,
IO is the synchronous RocksDB appendEntries method including its internal work.
These bounds differ from HyperRaft protocol-entry/replaceSuffix bounds. Earlier
JRaft RPC handling is outside its follower queue span. No all-follower value is
subtracted from first-ACK latency to invent network time.

## Position 12

For HyperRaft the inherited four categories are window intersections with commit
queueing, metadata persistence, completion publication/owner collection and the
remaining time to current computation. Already-running Apply may observe durable
metadata before the owner marker, so these are not four mandatory serial barriers
for every request.

For both engines, intersect [commit dispatch, current COMPUTE start] with the
leader's observed COMPUTE→INSTALL intervals. They cannot include the current
request and are nonoverlapping. Remaining time is exact but internally unsplit.
The two categories can interleave and must not be drawn as a strict two-step
execution sequence. HyperRaft's two-category view is an alternative to, not an
addition to, its four commit categories.

JRaft 1.4.1 `FSMCallerImpl`: onCommitted/enqueueTask 244–268; runApplyTask 399–475;
doCommitted 520–587; doApplyTasks 605–620. Source jar SHA-256 remains
`0aa1a58047ae16befbb2ac545d48f41a3f2028d08f7de9f06cddf555160a1ef3`.
Its Disruptor consumes/coalesces commits, retrieves logs and invokes the state
machine in order. See [pinned source review](source-comparison.md) and
[source artifact provenance](jraft-source-review.json). No separate committed-index
metadata write corresponds to HyperRaft positions 10/11. The remaining JRaft
6.787 ms has no independent queue/read/iteration markers; those shares are UNKNOWN.

## Prepared experiments and falsifiable gates — all NOT RUN

| ID | Missing boundary / proposed change | Ownership and invariant | Support / rejection criterion |
|---|---|---|---|
| P1 | Same peer/term/RPC/index identifiers at send, follower receive/handler, persistence, ACK publication, leader receive/enqueue/consume | Diagnostic adapter owns bounded scalar observations; no protocol mutation; export drops or ambiguous joins invalidate the sample | Complete same-request/peer paths for both engines; sums equal original spans; distinguish 8A/8E transport from queue residence |
| P2 | Bounded collection of already-completed storage receipts and same-term successful ACKs, coalescing redundant checks | Protocol owner retains callbacks, term transitions and errors; preserve higher-term/control/conflict handling, one outstanding commit receipt and bounded per-Group quantum | Reduce measured owner residence, 9C and 12C together with admission/E2E; reject if improvement is merely shifted to 12, low-load tails or other Groups regress |
| P3 | Follower actual physical batch sizes and force counts; isolate bounded coalescing | Storage owner preserves contiguous index/term order and ACK-after-durability; shared managed workers, no per-Group pool | Lower all-follower persistence and actual synchronization work without worse position 8/E2E; crash/restart, replacement, term/stop/failure tests must pass |
| P4 | Commit command preceding work and bounded append quantum | Ordered-storage owner; never overtake a dependent append or violate exclusive-operation drain | Reduce 12A with stable batching and cross-Group fairness; reject if more/smaller I/O increases E2E or P99 |
| P5 | FSM publication, consumption, coalesced index range, per-index read and iterator-entry observations | Benchmark adapter owns correlation; FSM still applies in order; record shared batch intervals once then intersect per request | Exhaustive nonoverlapping decomposition of position 12 on both engines; identify queue vs read vs preceding framework/business work before picking a tuning change |
| P6 | Commit-metadata coalescing only after recovery design | Storage/recovery owner; durable success and restart meaning unchanged | Crash boundary/recovery proof by tests plus fewer actual updates and better E2E; no permission to delete persistence merely because JRaft has no equivalent operation |

First add the missing diagnostic identities/markers (P1/P5); then isolate owner
progress (P2) and physical storage work (P3/P4) separately. P6 requires an explicit
compatible recovery design before implementation. No result is predicted from
summing overlapping spans or from removing an operation in a diagram.

## Reproduction

```sh
python3 -B scripts/benchmark/normal_path_breakdown.py \
  --input /path/to/downloaded/measurement --output /tmp/path-breakdown-data
python3 -B scripts/benchmark/normal_path_report.py \
  --source docs/benchmark/analysis/2026-11-07-autonomous-storage \
  --evidence /tmp/path-breakdown-data --output /tmp/path-breakdown-report
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

The presentation command reconstructs the bilingual reports and Mermaid sources;
render `.mmd` with Mermaid 11.17.2 for SVG. This method/verification document is a
review artifact, separate from the numerical reducer. Independent validation,
source hashes, diagram rendering and original-report preservation are recorded in
[verification.json](verification.json). No Java build is newly claimed for this
analysis/documentation-only refresh.
