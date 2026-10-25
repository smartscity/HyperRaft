# Write batching implementation

Status: SAME_GROUP_AND_RESULT_PATH_VALIDATED; final timed performance NOT_RUN.
User authorization on 2026-10-25 explicitly includes implementation,
internal interfaces, recovery adaptations, timed benchmarks, optional precomputed result
replication and an account example. This supersedes historical benchmark exclusions for
this task only. No push, tag, release or deployment is included.

Latest handoff: the user runs timed benchmarks and produces reports. No new timed
performance run is part of the final code verification. Commands are in
[the runbook](../../hyperraft-benchmark/WRITE-PATH-RUNBOOK.md).

Baseline: `b49ff261c2872b31a2fcc60cdb34f810a4c6676f`, clean worktree. The older remote
`e9343b0` is a locating clue, not this task's baseline. Original counter comparison
evidence remains in `Benchmark-JRaft-Quick-Acceptance-2026-10-25.md`.

## Goal and implementation gap

| Goal | Baseline | Treatment |
| --- | --- | --- |
| Storage batching for ordinary commands | Inbox dequeues one append; Leader calls single append | Bounded mailbox hands a list to the existing list storage port |
| Amortized durable publication | Segment/list support exists; each request publishes metadata | One metadata publication per append batch; commit stays a later publication |
| Overlapped local persistence and replication | Peers scheduled only after append completion | Send a bounded immutable batch to eligible caught-up peers; durable quorum unchanged |
| Precomputed results | StateMachine executes after commit | Optional isolated ordered preparation and deterministic result application |
| Cross-Group storage aggregation | Group-local files and metadata | Separate scope decision; shared executor is not shared force |

## Ownership and pattern opportunities

| Problem | Pattern | Decision and invariant |
| --- | --- | --- |
| Bounded append collection | Factory/Adapter | Reuse Tools Disruptor mailbox; no thread per Group |
| Capacity, bytes, waiting | Policy/value object and cohesive owner | AppendSettings + AppendMailbox; inbox serializes admission/drain/stop |
| Durable list mutation | Port/Adapter | Reuse LogStorage.append(List); no duplicate appendBatch port |
| Reserved log positions | Immutable batch | One in-flight ReplicaStorage operation; contiguous indices bound before submission |
| Physical observations | Observer | Isolated, non-authoritative callbacks; no request/entity labels |
| Business computation | Optional strategy | Keep domain rules outside Raft; result replication is distinct from storage batching |
| Replication retry lifetime | Immutable request/value object | Retain one bounded batch per peer and retransmit its original ID; never invalidate its ACK merely due to timeout |

The default batch has zero intentional wait: drain available backlog up to 32 entries
and 48 KiB (including storage envelopes). It adds no fixed latency to isolated requests.
Nonzero bounded waiting uses `nanoTime` from the first admitted request, never sleeps.
Ingress is at most 4096 requests and 64 MiB; the in-flight batch adds at most 48 KiB.
The storage limit and peer frame limit remain independent checks. Disruptor endOfBatch
does not define a durability boundary. Ordinary entries remain independent Raft records,
with independent result slots; storage batching creates no cross-entry transaction.

## Recovery and durability boundary

The initial batching phase preserves HRMD v1 and HRSG/HRRC v1. Existing recovery accepts
only records covered by durable metadata. Data force precedes metadata force, atomic
rename and directory force. Commit is learned later and remains separately published.
Follower suffix replacement already accepts a list and publishes the resulting bounds
once; conflicting suffixes still publish the truncation fence before destructive work.
Rotation, snapshot and poison-on-mutation-failure behavior remain authoritative.

No persistent or wire format changed. The normal same-segment append batch still
performs one data force, one metadata-file force and one directory force. A later
commit publication adds its own metadata and directory forces; rotation and
conflict truncation add their existing operations. This implementation amortizes
those calls across actual entries and does not claim one force for the system.

Local persistence and sending overlap only for a captured immutable batch whose
prefix and term/vote dependencies are already durable. The Replica owner defers
ACK processing until local I/O completes. Failed I/O stops the replica; an early
remote ACK cannot make an undurable local entry committable. Client success still
requires current-term majority commit and Leader apply. Retry ownership remains
inside the leadership session and is cleared on stop, removal or snapshot progress.

## Boundaries and remaining work

- Same-Group storage batching is implemented; cross-Group shared WAL is **not
  implemented**. Current owning Storage design and recovery files are Group-local.
  Shared I/O workers do not imply shared force. No evidence was found that the old
  shared-WAL performance goal was formally cancelled; it remains a separate
  persistent-format/recovery stage, not a completed item in this change.
- Metadata publication is batched using the existing accepted-lastIndex contract;
  replacing metadata with a shared WAL is not implemented.
- Result replication is an optional Strategy with caller-owned lanes. Each lane
  uses State transitions and one dependent batch, while independent Groups may
  proceed concurrently. Account business rules stay in the runnable example.
- Account snapshots include state, idempotent receipts and outbox intent atomically.
  Frozen R-05 defers external Sink delivery; the example does not send external events.
- Tests exercise injected I/O failure and child-process crashes. They are not a
  machine power-loss certification. No final-code performance multiplier is claimed.
- ByteBuddy diagnostic tools under `scripts/benchmark/diagnostics` support optional
  original-baseline attribution. Experimental worker-count/timeout overlays are
  isolated outputs, not production fixes or validated performance conclusions.

## Architecture and design-pattern review

New owners are AppendMailbox (count/bytes/wait), PrecomputationQueue (active credits),
PrecomputedLane (State transitions), AppendReplicationPlan (immutable send plan),
and AppendBytesObservation (non-authoritative metrics). Existing Runtime/Server
facades delegate. Existing core owners gain no set of three related mutable fields.
The mailbox Factory/Adapter, storage Port/Adapter and Observer are reused; application
preparation uses Strategy, and tracing uses a Decorator. Retry state remains with
the existing leadership session; a separate retry thread or unbounded attempt map
was rejected because one immutable outstanding request supplies bounded ownership.
No new module, dedicated pool, wire type or on-disk version is introduced.

The integration follow-up reuses the existing test fixture Adapter and child-process
lifecycle. TLS diagnostics distinguish timeout from nonzero exit and retain separate
generation/export logs. Replica observation diagnostics retain at most four node errors
within one polling attempt. Failed-test directories are preserved; successful-test
directories are still removed. No production state, executor or retry policy is added.

## Execution and validation ledger

The final Java 21 clean build and packaging passed in **21 m 18 s**, with all
98 tasks executed. The verified source contains the completed write-path changes,
account-report corrections and integration diagnostics. Source fingerprints remained
unchanged throughout validation. This is one complete green build, not merged outcomes
from selective reruns. Local commit is authorized after these checks; timed performance,
push, release and deployment are not part of this verification.

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
./gradlew clean build :hyperraft-benchmark:installDist -PincludeBenchmark=true \
  --max-workers=2 --no-daemon --console=plain
```

The actual command additionally loaded an archived Gradle init script that prints
full failure stacks; it does not filter tests or change test deadlines.

| Execution | Actual result |
| --- | --- |
| Final clean build and installDist | PASS; 655 Java tests, 0 failures/errors/skips |
| Complete integration suite | 185/185 PASS, including all three previously failing methods |
| Initial diagnostic rerun of those three methods | 3/3 PASS before the full clean build |
| Runtime / Storage / Server / Observability | 129 / 51 / 7 / 28 tests, all PASS |
| Benchmark module correctness, including real account replication and JRaft adapter | 32/32 PASS in the final clean build; timed performance NOT_RUN |
| Python scheduler/report tests | 22/22 PASS in 0.434 s; real child startup handshake and timeout cleanup verified |
| Current inventory gates | ACTIVE 131/131 PASS; ARCHITECTURE 22/22 PASS; MISSING_TEST 0 |

The three original integration failures were investigated without changing their
success predicates or deadlines:

1. `RebalanceAeronAcceptanceTest.unavailableSourceBlocksCleanupThenResumesAfterRestart`:
   previously exhausted the execution budget or failed during TLS setup; now passes
   both the diagnostic rerun and complete integration suite.
2. `RebalanceControlProcessAcceptanceTest.persistedPlanSurvivesProcessDeathAndRetiresItsChildWithoutRepeatingTheElection`:
   previously failed during TLS setup; now passes both runs, including actual Control
   process death, recovery and the single-trigger assertions.
3. `ReplicaStateProcessAcceptanceTest.killedLeaderRecoversAcknowledgedBusinessHistoryAfterSuccessorWrites`:
   previously missed a node's bounded Admin observation; now passes both runs with
   actual Leader kill, successor writes, restart and acknowledged-history checks.

The historical failed runs observed CPU speed limit 22%, scheduler limit 40%, and
load average up to 288. The successful follow-up observed scheduler limit 100%
and CPU speed limits of 46–66%; host pressure is a plausible contributor, not a
proven sole cause. The original generic TLS exception did not identify timeout
versus exit failure, so its exact cause cannot be reconstructed. No new production
protocol defect was reproduced in this follow-up, and the diagnostic changes do
not claim to repair one. The TLS 20 s limit, observation 30 s limit, governance
budgets, quorum and durable success assertions remain unchanged.

Historical failed builds and the earlier 652/655 merged result remain archived,
alongside the final complete build XML/logs, source and package fingerprints in
[the evidence index](../testing/evidence/2026-10-25-write-batching/README.md).
The Python fixture fix waits for a real startup handshake before testing its
existing 0.2 s timeout and checks child reaping.

New risk coverage uses the real list storage path, partial-write/force injection,
child-process crashes at data/metadata/commit publication boundaries, old-term
and repeated retry ACKs, bounded queue release, ordered COW debits/transfers,
individual results, idempotency, UNKNOWN_OUTCOME, and snapshot/orderly restart.
Account-specific process kills at every commit/apply/response boundary and
machine power-loss behavior are not comprehensively validated by these tests.

Pre-change binary and six fixed cases are captured under
`/private/tmp/hyperraft-write-batching-20261025`. Cases use 3 nodes in one JVM, 32-byte
counter commands, 5 s warmup and 10 s measurement: inflight 1, 8, 64, four Groups,
four Groups with 80% hotspot, and inflight 512. One iteration per case is a local
diagnostic comparison, not a dedicated hardware capacity certification. Raw commands,
JDK, exit status and timing are retained per case. Those historical measurements
precede the final code and are not its acceptance report. The user owns final
timed execution and performance analysis at this handoff.
