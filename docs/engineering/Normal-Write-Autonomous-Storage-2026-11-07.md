# Autonomous ordered storage consumption

Status: IMPLEMENTED; local and hosted correctness/architecture gates PASS.
Hosted comparison COMPLETE; stable performance adoption NOT_MET.

The user explicitly requires completing admission/storage-consumption decoupling,
not another small ahead-reservation buffer. This compatible internal change keeps
the frozen public, wire, persistence, local-durability and commit/Apply contracts.
The prior candidate and reports remain historical evidence, not acceptance here.

## Ownership and acceptance

The protocol owner validates leadership, reserves contiguous logical indices,
binds local result slots and publishes immutable append commands to a bounded
storage queue. Shared storage workers consume and coalesce adjacent commands,
persist in order and publish completion without waiting for the protocol owner
between batches. Protocol callbacks, replication progress and success decisions
remain on the protocol owner. No per-Group thread or executor is introduced.

The decisive test withholds protocol completion collection after several batches
are admitted: all those batches must reach durable storage in index order, while
receipts remain incomplete until the owner consumes completions. Merely moving
requests to a queue consumed by the protocol owner does not satisfy this task.

| Object | State and responsibility | Thread / lifetime |
|---|---|---|
| LeaderLogReservations | Term-scoped logical index allocation and request binding; no pending queue | Protocol owner |
| OrderedStorageQueue | Bounded accepted commands/completions, credits, FIFO worker scheduling and terminal state | Short synchronized handoffs; I/O outside its monitor |
| StorageWrite | Typed immutable append or action command; append coalescing preserves term, contiguity and batch bounds | Shared storage worker |
| ReplicaStorage | Existing stable internal facade; invokes protocol callbacks and storage publication | Protocol owner; delegates queue ownership |
| LeaderAppendFlow | Validates and submits reserved batches; no waiting-for-idle flushing loop | Protocol owner |
| ReplicaAgent / ReplicaProtocol | Orchestrate completion, memory-safe progress, admission and full barriers | Existing dispatcher |

Outstanding append payload and receipt retention is bounded by the existing
AppendSettings capacity/queuedBytes, including running and completed-but-uncollected
work. Ingress has its separately configured bound. One commit command has reserved
control capacity; its owner notification must finish before another commit is
admitted. Actual append calls keep maxEntries/maxBytes. The existing two-batch
buffer is replaced, not supplemented by an unbounded queue. Memory bounds and
benchmark capacity alignment must be reported explicitly.

Exclusive term/vote, snapshot, truncation, membership and cold-read work starts
only after earlier storage completions have been collected. Queued peer/control
messages suppress fresh ahead admission, bounding the backlog before a transition.
Old-epoch commands finish before the owner changes term; none cross a persisted
new epoch. An I/O failure stops consumption of later commands, rejects their
futures and fails the replica. Stop rejects unstarted append/commit commands and all receipts, waits
for already executing I/O, and never runs late success callbacks. Accepted exclusive
resource preparation/read/cleanup still drains so snapshot owners can finish
closing the resulting handles. Shutdown does
not close log resources before accepted executing I/O retires.

Leader commit eligibility uses durable log progress and correlated peer ACKs.
A monotonic commit command can queue behind already accepted appends and ahead
of later ones without requiring an empty append queue. Apply notification still
follows durable commit completion on the owner. Reserved indices cannot vote,
commit, Apply or complete client success. At most one commit receipt is pending.

The worker yields after a bounded number of physical commands by resubmitting
to the existing shared executor, so one busy Group cannot own a worker forever.
Executor rejection must terminate accepted work rather than lose a wakeup or
leave a future pending. The queue lifecycle owns this behavior, not ReplicaAgent.

## Architecture and pattern review before implementation

Production-source inventory and dependency scan precede changes. Scoped findings:
P1/K and P1/G: queue order, terminal receipts and shutdown drainage need one owner;
P1/B: protocol state must never migrate to the storage worker; P2/O: the existing
single-operation facade needs an ordered consumer collaborator. Core remains
infrastructure-free. Unrelated repository refactoring is outside this task.

| Candidate | Decision and reason |
|---|---|
| Command / Value Object | Use typed immutable storage commands and receipt identity |
| State | Central queue lifecycle and terminal failure; reuse existing Raft role state |
| Factory / Adapter | Reuse managed shared executor and existing storage/mailbox adapters |
| Observer | Reuse completion signal; it wakes but never mutates protocol state |
| Pipeline / Template | Ordered consume/coalesce/persist/complete skeleton in queue owner |
| Facade | ReplicaStorage delegates; no new public abstraction |
| Strategy / Policy Object | No new selectable algorithm; fixed bounded consumption policy |
| Abstract Factory / Builder | No new family or public configuration surface |
| Chain / Specification | Existing stable validation does not warrant extra handlers |
| Decorator | Reuse prebound observations without protocol metrics fields |
| Composite | No component tree; unnecessary |

## Verification plan

Deterministic: autonomous multi-batch persistence without owner collection,
coalescing across admission batches, count/byte and completion-retention bounds,
append/commit FIFO ordering, bounded worker yielding, rejection, disk failure,
stop before start and during I/O, old-term/control barriers and no early receipts.
Run relevant Runtime tests, full clean build/native probes, integration and
architecture gates before timing. Adapt assertions that assumed owner-driven
disk progression; preserve durability, epoch and terminal-result assertions.

Hosted comparison will retain the old source and bilingual reports, align JRaft
settings, and distinguish consumer changes from capacity changes. Declare the
final matrix/budget before dispatch, collect all raw samples, reject interference
or incomplete evidence, and compare probe-free E2E plus all twelve positions.
No merge, tag, release or deployment is authorized.

## Concrete hosted matrix (before dispatch)

72 samples: BASE (prior bounded-admission implementation at fe916b7), WIDE (same
code with only pending count/byte capacity increased), CANDIDATE (autonomous
consumer), and JRaft 1.4.1; each at replication windows 1/2. Three ordered rounds,
empty and 4096-record preloaded history, 4096 measured requests per probe-free
case, plus separate 2048-request diagnostics. Each case uses a separate
512-request warmup fleet. Total measured requests: 245,760. Arrival concurrency
64, shared account model, 29-byte request, 32-entry/49,152-byte batching settings.

The common JRaft adapter uses aligned 4096 Disruptor slots (previous report: 1024)
and sync/syncMeta. Its queue slots represent events, not exactly the same retained
entry/byte credits as HyperRaft; do not claim equivalent maximum memory. WIDE
bounds its pending entries by the same configured capacity, excluding its one
active batch; CANDIDATE includes all queued/running/uncollected appends. With 64
in-flight input requests these enlarged bounds are not expected to bind, but
actual measurements, not that expectation, determine the conclusion. Actual disk
batches and force counts are not made equal by matching configured limits.
HyperRaft probe-free cases configure 4096 entries / 64 MiB; diagnostics configure
256 entries / 1 MiB, identically across the three Runtime variants. Keep those
populations separate; their difference does not isolate probe overhead.

Expected timed execution about 20–30 minutes on the same 2-vCPU hosted runner
class; hard measurement budget 4200 seconds, 120-second child bound, 120-minute
workflow bound including correctness/controls/reduction. No automatic timed retry.
All controls must pass common-harness/native trace compatibility before timing.
Any missing sample, nonzero child status, dependency/source drift, unaligned native
settings, failed request/history agreement or native signal interference invalidates
acceptance; retain partial evidence and report the failure. Low-load and dedicated
multi-machine capacity remain separate, NOT RUN performance scopes.

The predeclared descriptive performance adoption check requires, for W1 and both
probe-free workloads, a lower pooled mean, no P99/P99.9 regression, and lower
means in each of the three rounds against both BASE and WIDE. Failure is NOT_MET,
not grounds to discard samples or automatically rerun. This is not a statistical
significance test or SLA. Window 2 remains a separately reported sensitivity check.
Correctness acceptance and completion of the architectural change are separate
from adoption of its measured performance.

## Final local validation and architecture review

Executed with Java 21.0.12 and Gradle 8.14.5:

```sh
./gradlew -PincludeBenchmark=true clean build \
  :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:installDist \
  --offline --continue --no-daemon --console=plain
```

PASS in 31m26s; all 100 tasks executed. Standard JUnit: 779 tests, zero failures
or errors, four deliberate opt-in skips separately covered by the six passing
native probe tests. The standard total includes 198 integration and 163 Runtime
tests. All 97 Python analysis tests passed. Fresh HyperRaft/JRaft native fixtures
each correlate all 128 requests; both offline fixture validators passed.
ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0.

The initial test adaptations exposed snapshot-shutdown resource handoffs that
must still drain accepted exclusive I/O. The final implementation preserves that
contract while cancelling unstarted ordinary append/commit commands. Native
coverage also required instrumenting the new credit-aware mailbox overload and
keeping every peer preparation opportunity observable. The final gates above
ran after these fixes; coverage assertions were not weakened.

Architecture review: PASS. The queue owns scheduling, command retention, credits
and terminal lifecycle; logical index allocation stays in LeaderLogReservations.
ReplicaStorage delegates; ReplicaAgent gains no new mutable protocol state.
No public API, wire/persistence format, module, dedicated thread or pool changed.
Core remains infrastructure-free. Pattern review: PASS; Command/Value Object,
the queue-owned lifecycle, existing facade and completion observer fit the stated
responsibilities. Separate pluggable strategies and new factory families remain
unnecessary. This review is not a proof of all possible protocol executions.

The bilingual report generator and fourteen diagrams passed historical-data
format/render checks, including UNKNOWN marker-skew handling. Those fixture
values are not new measurements. All 169 existing report files remain byte-for-byte
unchanged. Evidence: [local gates and logs](../benchmark/evidence/2026-11-07-autonomous-storage/README.md).

## Hosted outcome

[Actions 42376878427](https://github.com/smartscity/HyperRaft/actions/runs/42376878427)
completed successfully on attempt 1 at measured source
`0f960e471bb3db60445af70c0f5672224a79c46d` (production implementation `7f284e7`).
All 72 samples and 245,760 measured requests passed validation. The timed matrix
took 1131.44 seconds within its 4200-second bound. Hosted JUnit/gates match the
local totals above. The complete ZIP digest matched GitHub; all 17 original CI
report files were reconstructed byte-for-byte from the pinned report generator.

| Probe-free W1 | BASE Mean / P99 ms | Candidate Mean / P99 ms | JRaft Mean / P99 ms |
|---|---:|---:|---:|
| Empty history | 18.647 / 35.991 | 18.296 / 63.495 | 10.055 / 26.701 |
| Preloaded history | 13.000 / 23.856 | 13.580 / 24.419 | 7.708 / 18.962 |

This implementation satisfies autonomous disk progression but does not satisfy
the declared performance adoption check against either BASE or WIDE. The small
empty-history mean gain accompanies a large P99 regression; history means regress
in all three rounds. W2 does not rescue the candidate's means.

Diagnostics locate concrete tradeoffs: position 6 falls 7.533→3.589 ms and position
9 falls 35.100→32.420 ms, but admission rises 4.850→5.347 ms and position 12 rises
10.979→15.699 ms. Ingress residence remains 4.387 ms; retained append-entry peaks
58/62/64 never exhaust the 256-entry diagnostic capacity. Candidate append receipts
number 767 versus BASE's 412 physical-batch callbacks; physical appends increase
412→590 and mean entries fall 14.91→10.41. These are observed workloads and source
dependencies, not independently isolated causal shares.

Position 12's growth lies in commit queueing (0.714→3.473 ms) and the span from
metadata completion to the owner commit marker (1.234→3.857 ms, including publication),
while metadata I/O remains about 2.66 ms. Position 9's gain mainly precedes first
send; its remaining observed-prerequisite-to-dispatch mean is still 4.104 ms.
JRaft accepted-to-first-send is 2.408 ms versus candidate 14.519 ms. Its realized
disk batches are smaller (7.95 entries), so a presumed larger JRaft disk batch is
not an explanation for its lower measured persistence time in this run.

Next candidates, NOT RUN: bounded owner completion collection with coalesced
commit/replication checks; reason-specific ingress/ACK fairness measurement;
consumer batch-size stabilization; send-eligibility/window correlation before
exposing admitted memory logs to replication; separate segment/metadata/directory
sync measurements. Preserve epoch, recovery, per-request receipt and shared-worker
fairness contracts. Do not adopt the current bundle as a proven performance win.

The final report enriches the original artifact with existing-event batch counts,
queue occupancy and clearer bilingual explanations. Producer Java, build inputs,
raw requests and timing boundaries are unchanged; analysis-only source drift is
recorded explicitly in verification evidence. Reports:
[中文](../benchmark/analysis/2026-11-07-autonomous-storage/final-report.zh-CN.md) /
[English](../benchmark/analysis/2026-11-07-autonomous-storage/final-report.en.md).
