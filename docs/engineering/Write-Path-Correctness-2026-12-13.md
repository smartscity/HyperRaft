# Write-path repairs and verification on 2026-12-13

HyperRaft v1 moved from `52858aa` to `bbf1c5b`. The repair preserved the public
API, wire and storage formats, and the existing commit, Apply and uncertain
write semantics. The correctness checks passed. In the local short run,
repaired HyperRaft still had higher mean and P99 latency than JRaft in both
rounds. The full paired comparison remains **NOT RUN**.

## Issues and acceptance evidence

| Risk | Implementation owner | Acceptance evidence |
| --- | --- | --- |
| Old reply on a reused endpoint | [Client request lanes](../05-Code-Level-Design/09-Client/01-Client.md#correlation-and-completion) | `ClientDeliveryIntegrationTest`, `ClientRequestIdsTest` and `TransferAdminAeronTest` |
| Callback starvation or lost results on shutdown | Client result delivery | `ClientResultDeliveryTest` and a stalled continuation in a three-node cluster |
| Compacted peer never catches up | [Replication progress](../05-Code-Level-Design/04-Replication/03-Progress-Conflict-Catchup.md) and correlated runtime window | `CompactedFollowerCatchupTest` and a real empty tail probe in `ReplicaElectionPersistenceTest` |
| Continuous reads or missing confirmations | [ReadIndex batch](../05-Code-Level-Design/08-Runtime/06-Read-Index.md) | `ReadIndexCoordinatorTest` and the sustained-read case in `ReplicaElectionPersistenceTest` |
| Slow Apply retains expired ingress or loses a waiter | [Precomputation queue and flight](../05-Code-Level-Design/08-Runtime/09-Result-Replication.md) | `PrecomputationQueueTest` and `AccountReplicationTest` |
| Missing account or stale receipt | Account example computation and receipt | `AccountComputationTest` includes replay, snapshot and the final receipt slot |
| Wrong returned balance or version | Fixed account driver | `NormalMatrixTest` rejects corrupted fields independently of replica agreement |
| Per-entry file I/O | [Segment writer](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md) | `SegmentBatchWriteTest` checks calls, force order, short write, restart and byte identity |
| Native publication stalls another peer or ACK waits for a poll | [Aeron transport](../05-Code-Level-Design/07-Transport-Aeron/00-Overview.md) and [Replica inbox](../05-Code-Level-Design/08-Runtime/02-Replica.md) | `AeronOfferDisciplineTest` and `ReplicaInboxBackpressureTest` |

## Local timed smoke run

The common harness and working directory were at `bbf1c5b`. For the pre-fix
cases, the runner loaded the `52858aa` runtime JARs. Use `runtimeCommits` and
the JAR hashes in `run.json` to identify each runtime. Every child's
`environment.gitCommit` identifies the common checkout.

The run used one embedded Group, three replicas, no preload, a 29-byte
payload and 64 in-flight requests. Each of the six timed cases completed
1,024 writes with zero driver drops. The order was pre-fix, JRaft 1.4.1,
repaired, then the reverse. Two separate diagnostic cases correlated 128
requests each. The run's `PASS` records successful collection and validation.
It does not establish performance parity.

See the short-run report in [English](../benchmark/analysis/2026-12-13-write-smoke/final-report.en.md)
or [简体中文](../benchmark/analysis/2026-12-13-write-smoke/final-report.zh-CN.md)
for the measurements and their limits.

## Ownership and design choices

* Client request lanes use a shared positive correlation sequence with a
  randomized starting point across process starts. The Client session owns a
  bounded result delivery adapter shared by all Groups. Reserve space before
  submitting a request. Move completion of exposed futures off the RPC worker,
  including failures, without executing user callbacks on the protocol lane.
  Preserve read cancellation and the original write outcome decision.
* Replication progress owns conflict handling. Probe an advanced compacted
  prefix only within the local durable log. Hints cannot acknowledge data.
  Retain term, peer, sequence and window checks in the replication session.
* Replica scheduling budgets read work alongside protocol and write work.
  The frozen ReadIndex batch owns outstanding votes. Retry missing confirmations
  under the existing round identity, membership and deadline checks.
* The precomputation queue reaps unsent waiters independently of the active
  batch. The existing lane states retain ownership of submitted work.
* Account example decisions must replay deterministically. Reject unknown
  accounts and prevent capacity rejections from acquiring a different intent's
  receipt. Check all returned transfer fields in fixed runs.
* The segment writer groups complete v1 records into bounded writes. Preserve
  the existing file force, metadata publication and recovery sequence.
  The benchmark adapter distinguishes configured slots from data RPC limits,
  and distinguishes append body size from snapshot copy size.

These are local policies, adapters and existing state machines. No new Core
infrastructure, per-Group worker, protocol mode or storage format is required.

## Performance acceptance

Retain the separate transport and replica loops here. The experimental shared
loop at bd8a6a1 needs independent switches for loop placement and ready work
scheduling against its C1 checkpoint. Measure inbound to ACK consumption, idle
intervals, scheduling pauses, CPU per success and submission to result delivery.
Do not import the shared loop or admit non-durable data as a vote.
Compare the same result boundary, durability, workload, diagnostics and effective
window. First require mean and P99 parity at both history sizes, then mean at
most half JRaft with P99 no worse. Include remote API, multi-process, multi-Group
and sustained runs separately. Operation counts and correctness tests cannot
establish these timing targets.

## Peer transport

The native publication lifecycle and offer stay serialized with close. Use a
separate, short admission lock shared only by producers and the close boundary.
A peer send may enqueue or report pressure while another endpoint is registering
or attempting an offer. The single consumer samples the reserved credit count
once per turn, retaining a credit across every retry. No new poller or timer.
This isolates admission from native waits. It cannot remove registration delay
from the transport worker itself.

The Replica inbox arms a one-shot signal for the existing dispatcher on an
empty peer check. The next admitted peer message wakes that dispatcher even
during an eligible storage overlap. Coalesce further signals until rearmed.
This changes neither inbox order nor storage eligibility. The periodic poll
remains the fallback. No transport callback performs protocol work.

## Additional failure cases

The separate Control client also reused correlation IDs. Share the internal
request sequence and delivery adapter across the three RPC types while keeping
each Client's resources, admission and typed errors separate. Only module
implementation classes need cross-package visibility. Reentry from a delivery
worker when both workers are in continuations must fail before dispatch, to
avoid both workers synchronously waiting for work queued behind themselves.
Blocking work still belongs on an application executor.

In an active precomputed batch, expiring one waiter may run a callback that
crosses the last deadline. The flight must complete every waiter before
closing its result slot and retain its admission charge until the Apply
dependency resolves or the owning stage terminates.

## Full paired comparison (NOT RUN)

The legacy schedule remains available for existing artifacts. Under JRaft
1.4.1, configuring the replicator with one slot allows two data RPCs. The
`--effective-pair` option compares that with a HyperRaft two-request, 98,304-byte in-flight
budget. Both use at most 32 entries. JRaft's 49,152-byte append body threshold
is distinct from snapshot copy size and from HyperRaft's record bound.
A source-derived limit cannot establish observed occupancy. Native adapters
retain that distinction in `nativeSettings.replicationPolicy`.

From a clean checkout, set `JAVA_HOME` to JDK 21 and run the fixed-operation
compatibility check. If you already followed the [write-path runbook](../../hyperraft-benchmark/WRITE-PATH-RUNBOOK.md#normal-account-writes-across-engines),
keep its `RUN_ROOT` and skip the completed steps.

```sh
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:installDist
export JAVA_OPTS='-Dbenchmark.observe=true'
RUN_ROOT="$(mktemp -d /tmp/hyperraft-write-check.XXXXXX)"
python3 -B scripts/benchmark/normal_five_changes.py compatibility --effective-pair \
  --output "$RUN_ROOT/compatibility" --data-root "$RUN_ROOT/compatibility-data"
```

With separate timing authorization, use the same shell for the full run and validation.

```sh
python3 -B scripts/benchmark/normal_five_changes.py run --effective-pair \
  --output "$RUN_ROOT/paired" --data-root "$RUN_ROOT/paired-data"
python3 -B scripts/benchmark/normal_five_changes.py validate --effective-pair \
  --output "$RUN_ROOT/paired"
```

The summary separates completed collection from `performanceTargets`. Each of
the six fixed-work pairs has its own mean and P99 ratios. All six must pass
for the corresponding all-round flag. The six diagnostic samples never enter
those ratios. This remains a single-JVM embedded comparison. It cannot prove
remote Client delivery costs or multi-host performance. Do not use the old
63-sample report renderer for the new 18-sample plan.

## Build and correctness verification

Java 21 completed a clean offline build in 33 min 19 s. The initial build was
cancelled after review found the last-waiter deadline race and the Control
correlation reset. The test counts below refer to the subsequent clean build.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=3 clean build -PincludeBenchmark=true :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
python3 -B scripts/benchmark/normal_five_changes.py fixtures --output hyperraft-benchmark/build/fixed-stage-case-fixtures
```

- Gradle reported 803 default test entries, 799 passed and 4 gated diagnostic
  methods skipped. The opt-in diagnostic task executed those methods as six
  passing cases. In all, 805 passed, including 201 integration tests, with
  zero failures or errors. The Python suite passed 92 of 92 tests.
- The existing inventory evaluator passed 131 active and 22 architecture gates,
  with zero missing tests or misclassifications.
- Original issue probes against the packaged JARs returned 91 only after
  its own Apply, allowed an ambiguous timeout while a continuation was
  blocked, and recovered the compacted follower at index 13. An advanced
  hint alone left the match at zero.
- A 32-record small-payload append took one segment-data adapter write,
  down from 32, with unchanged force boundaries. This is an operation count.
- Both default fixed-work diagnostic fixtures were accepted. A separate
  EFFECTIVE_V1 correctness check against the packaged JARs validated 128
  complete timelines per engine, all three HyperRaft configurations, the
  JRaft leader settings, replica agreement, history and calculation placement.
  The checkout included uncommitted source and was accepted only as a fixture.
- Architecture review retained the existing module dependencies, public
  application and administration contracts, wire and disk formats. Internal
  request components are shared between Client packages. The result delivery
  adapter adds two bounded workers per active Client, shared by all Groups.
  No forced write or Apply boundary was removed.
- The full 18-sample paired run, multi-host and soak validation remain
  **NOT RUN**. No deployment was performed.
