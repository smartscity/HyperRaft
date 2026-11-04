# Normal-write follow-up: five independently verified changes

## Scope and authorization

The user approved sequential implementation and verification of the five changes
in the 2026-10-31 attachment. Base: `52f3728` (runtime measured at `83c9c06`).
Preserve prior reports and unrelated RECORD/SBE edits. No merge, tag, release or
deployment is included. Correctness is separate from performance acceptance;
theoretical 35–50% targets are hypotheses, not results.

## Objects, ownership and compatibility

1. Storage owns a bounded immutable durable replication view, including prefix
   identity. File storage returns MISS without disk I/O or its mutation monitor.
   Runtime retains its single I/O slot and allows only memory replication during
   an explicitly classified Leader APPEND. Destructive storage/term/snapshot
   operations remain barriers. Replication owns batch policy; session owns sends.
2. The shared benchmark account model owns immutable receipt and event history.
   A persistent index/sequence shares unchanged structure; public State inputs
   remain defensively copied. Both engines use the same selectable model, with
   the original model retained for baseline reproduction.
3. The leadership session owns validated remote acknowledgements pending local
   durability. Commit eligibility remains bounded by local durable lastIndex,
   current term and quorum. Stop, reconfiguration and conflict retire claims.
4. A bounded peer window owns request/byte budgets, send cursor, retry identity
   and out-of-order retirement. Default remains one; experimental 2/4/8 require
   correctness evidence before timing. No wire or durable format change.
5. Agent owns bounded continuation order. Inbox owns admission and queued work;
   extraction transfers ownership to the single dispatcher before callbacks run
   outside the monitor. Shutdown must reject or finish every accepted request.

## Pattern candidates

| Problem | Decision | Reason |
|---|---|---|
| Durable memory view | Value Object + Storage port/adapter | Prefix and entries form one validated immutable identity |
| Cache observation | Reuse decorator | Server wrapper must preserve the optional storage capability |
| Account histories | Persistent composite + Strategy | Shared immutable roots and explicit old/new model choice |
| Early ACK / multiple flights | Domain state machine + bounded window | Claims and resource invariants belong together |
| Assembly | Reuse existing factories | No additional workers or per-Group pools |
| Inbox | Reuse typed commands and bounded mailbox | Explicit transfer and failure ownership |
| Scheduling | Bounded policy in existing Agent | No new lifecycle hierarchy or generic scheduler |
| Abstract Factory / Template / Chain / Facade / Specification | Not introduced | No independent family, pipeline, validation or API variation |

## Validation and phase ledger

Each phase receives its own local commit after relevant correctness checks and
architecture/pattern review. No phase gets performance PASS without a matched
experiment. Preserve ordinary writes, force-before-publication, immutable state,
full idempotency/outbox history and success-after-Apply semantics.

| Phase | Local commit | Falsification checks | Status |
|---|---|---|---|
| 1 memory replication | `5d91d7f` | Block new append force; old durable prefix still sends. MISS, eviction, poison, truncate/snapshot and recovery boundaries | CORRECTNESS_PASS; TIMING_NOT_RUN |
| 2 history sharing | `452267e` | Same requests and initial history for both engines; old roots unchanged, duplicates, failures, snapshots, full ordered history | CORRECTNESS_PASS; TIMING_NOT_RUN |
| 3 early ACK | `db43e64` | ACK before local durability cannot commit/apply/succeed; later durability promotes without retransmission; failure/term/conflict invalidation | CORRECTNESS_PASS; TIMING_NOT_RUN |
| 4 window | `3e4935c` | 1/2/4/8 count and byte bounds; reorder, retries, stale ACK, conflict, snapshot and leadership loss | CORRECTNESS_PASS; TIMING_NOT_RUN |
| 5 continuation/inbox | `a337f09` | Handler outside monitor; overload/stop exact completion; bounded progress and multi-Group fairness | CORRECTNESS_PASS; TIMING_NOT_RUN |

Applicable integration and full-build gates run after the isolated checks.
Performance comparisons must use identical fixed work/history and both old/new
shared business models, report E2E and same-request 1+9+12, successful throughput,
rejections, memory and tails. Never sum stage percentiles. Any new timing run must
record case count, budget and invalidation criteria before dispatch.

### Phase 1 implementation review

Added the optional LogStorage capability and immutable prefix/batch value. The
File adapter validates metadata identity, health and destructive generation;
reopen starts cold. Existing 256-entry/1 MiB cache limits and 32-entry/48 KiB
replication policy remain. ObservedLogStorage delegates the capability. Runtime
classifies only Leader append as permitting memory replication; other operations
remain barriers. A bounded peer-queue pass cannot repeatedly recycle misses in
one owner turn. ACK handling remains behind local completion in this phase.

Targeted Gradle tests passed (Storage, Runtime, Replication, Server; 3m05s).
The new real-owner fixture sends old durable entries while the next append task
is held. Real FileLogStorage force-latch tests separately prove nonblocking view
capture, no unpublished entries, destructive-transition MISS, poison failure,
cold reopen and unchanged replacement identities. These are complementary
boundary tests, not an end-to-end network timing result. No format, wire, quorum,
force ordering or client success boundary changes. No new worker or three-field
expansion. Whole-repository clean build and timed Benchmark remain NOT_RUN at
this phase checkpoint.

### Phase 2 implementation review

The benchmark-owned `ReceiptHistory` AVL index copies a logarithmic search path;
`OutboxHistory` copies four bounded 32-reference tree blocks per event. Only final
package-owned immutable implementations bypass State's defensive copying. Public
mutable inputs remain copied. Account balances keep their existing bounded copy.
`AccountHistoryPolicy` is an explicit Strategy shared by both native adapters:
`-Dhyperraft.benchmark.accountHistory=COPY` reproduces the old business model;
`SHARED` is the new default. Reports record the selected model. No Raft schema,
snapshot bytes, receipt retention, capacity, idempotency or result semantics change.

Account and four-way adapter tests passed in 1m03s. New checks compare 2,048
identical mixed-success requests across both models, old roots, retries/conflicts,
byte-identical snapshots, restore and subsequent execution; randomized 65,536-ID
index/outbox checks cross every block boundary and validate capacity and immutable
views. Native account replication/restart and both engine adapter checks remain
included. Allocation and timing improvement are NOT_MEASURED. The first Gradle
attempt omitted the benchmark-module opt-in and failed before task execution;
the corrected command used `-PincludeBenchmark=true` and passed.

Pattern review: domain-owned persistent composites plus explicit history Strategy;
no generic utilities, new dependencies, workers, mutable state bags or protocol
responsibility expansion. The only new StateMachine collaborator is the immutable
policy. Full clean build remains scheduled after all phases.

### Phase 3 contract and verification

`PendingDurableAcknowledgements` owns one payload-free validated claim per peer
(maximum 1,024 peers). The session transfers an early successful response into
that ledger, blocks new sends for that peer, and promotes only after local durable
lastIndex covers the claim. Stop/start, snapshot installation and peer removal
retire claims. Invalid request/term/range responses cannot discard a retryable
request. Only a same-term successful response at the ordinary inbox head may be
observed during a classified Leader APPEND; votes, higher terms, conflicts and
other storage operations preserve ordered barriers. The storage worker still
never handles peer progress. COMMIT storage submission and Apply remain gated.

The ACK timeline now means remote acknowledgement observation; it can precede
local durability. Commit-ready still requires both and no success boundary moves.
The real-owner early-ACK fixture and session tests verify promotion without a new
ACK or retransmission, local-bound clamping, invalid-response retry retention and
epoch-loss cleanup. Performance status remains NOT_RUN.

### Phase 4 window design

`PeerReplicationWindow` owns each peer's bounded ordered request set, retained
bytes, retry deadlines and send cursor. The Session owns effective peers and
local-durability qualification. An ACK for a later request proves its contiguous
prefix, permitting retirement of earlier requests; stale conflicts to retired
IDs are ignored. A valid conflict or partial success clears speculative later
requests and resets sending to confirmed progress. Retries preserve IDs/payloads.
Snapshot/term/peer removal clear the window and pending claims. The window never
changes quorum rules or counts sent-but-unacknowledged entries as matched.

Explicit `ReplicationWindowSettings` supports 1/2/4/8 requests and a finite byte
budget; default remains one request and 48 KiB. Admission conservatively reserves
room for one maximum 48 KiB replication batch. Existing configuration constructors
retain their default behavior. Settings are immutable once the Replica starts.
Server assembly applies the same setting to initially hosted and later joined
replicas. Benchmark-only system properties select experiments and reports record
the effective setting. No global production system-property switch is added.

### Phase 4 implementation review

The bounded peer window and explicit startup configuration are connected to
initial and dynamic replica assembly. Default remains 1. Six window tests cover
1/2/4/8, count and byte caps, immutable retry identity, later-ACK prefix retirement,
stale conflict, snapshot and epoch cleanup. Runtime 140, Replication 10 and Server
7 tests passed (157 total, zero failures/errors/skips, 2m13s). Four real three-node
128-request fixtures passed for 1/2/4/8 (33s), preserving every replica's complete
history. Native diagnostic tests passed in 23s, including both engines and storage
probe validation. No timing comparison has run.

Observers now support old and new storage submit signatures and explicitly record
memory hits. Offline reconstruction supports multiple identities, count/byte bounds
and cumulative ACK retirement; occupancy uses interval union. The initial new
multi-flight reducer test caught overlapping intervals; it was corrected and all
77 Python tests passed. The old single-flight assertions remain supported.

Architecture/pattern review: PeerReplicationWindow owns request resources and
send progress; PendingDurableAcknowledgements owns local-durability qualification;
ReplicationProgress remains confirmed quorum state. Existing factories/immutable
configuration are reused. No worker, protocol type, wire or durable format changes.
Public configuration construction remains source/binary callable through retained
constructor overloads; the new record component participates in value equality.

### Phase 5 ownership contract

Agent completion can fall through into its existing single bounded pass only when
the storage callback leaves the slot empty. It never loops completions or drains
all ingress; a callback-submitted operation remains a barrier. This changes one
scheduling turn, not Group thread ownership, spinning or queue capacity.

Inbox extraction transfers one typed `ReplicaInboxWork` to the dispatcher under
its short monitor; protocol handlers run afterward. Appends clone at most 32 KiB
before admission locking. The work owns exceptional completion until the handler
transfers it onward. Agent already serializes step and stop; Inbox.stop rejects
queued work while extracted work belongs to the executing owner. No accepted
future may be lost merely because the handler throws. Command is adopted here
for typed ownership, not a weak Object queue or a generic task bag.

### Phase 5 implementation review

Runtime regressions pass after adding callback-outside-lock, concurrent admission,
queued-versus-extracted shutdown ownership, exception completion and bounded
same-turn continuation checks. The first run failed the snapshot cancellation
rejection fixture because cleanup was now submitted in the completion turn before
the fixture shut down its executor. Injection now shuts down after actual I/O but
before its owner continuation; all failure/resource assertions remain. Final run:
143 Runtime tests, zero failures/errors/skips, 2m02s. This is an intentional
scheduling change verified at the operation boundary, not a removed assertion.

Architecture review: no new mutable Agent fields, loops, worker or admission
capacity. Typed extracted commands own terminal callback failure behavior;
protocol algorithms remain in their existing flows. Stop/step serialization
remains in Agent. Performance and cross-Group impact still require the matched
experiment and full integration gate.

## Bounded hosted experiment plan

Run after full local correctness gates, on one GitHub Actions Ubuntu 24.04 runner,
Java 21, three replicas and the driver in one JVM, 1 GiB heap, native synchronous
storage. This is not dedicated or multi-machine capacity evidence. No release.

One final common benchmark JAR supplies both business models and both engines.
Runtime sources are pinned to R0=52f3728, R1=5d91d7f, R3=db43e64, R4=3e4935c,
and R5=the final harness checkout (production main equals a337f09). Phase 2 uses
R1 runtime plus SHARED business state, so that comparison changes only the shared
business algorithm. Both JRaft COPY and JRaft SHARED are explicit controls.

Eleven variants: R0 COPY, R1 COPY, R1 SHARED, R3 SHARED, R4 windows 1/2/4/8,
R5 window 1, JRaft COPY and JRaft SHARED. For each variant run three rounds in
forward/reverse/rotated order. All children are serial and start fresh fleets.

- 66 uninstrumented fixed-work samples: 4,096 requests, 64 inflight, 29-byte command;
  empty or 4,096-request initial history; separate 512-request warmup fleet.
- 33 diagnostic samples: 2,048 requests, empty initial history, 64 inflight;
  separate 512-request warmup. Same request IDs and count across every variant.
  Diagnostic timings are never subtracted from uninstrumented results.
- Measurement budget 4,200 seconds; each child at most 120 seconds; entire workflow
  at most 110 minutes including builds and correctness checks. Expected hosted
  time roughly 35–75 minutes depending on startup/storage. No automatic repeats.
- Failure, timeout, dropped/failed fixed-work intent, missing trace, signal dump,
  unknown environment, source/binary drift or digest mismatch invalidates the
  affected run and stops further timing. Preserve all partial evidence.
- Joint outcomes: E2E Mean/P50/P99/P99.9, success TPS, all intentions, CPU/Java
  allocation/GC and lifecycle RSS, all twelve stages, same-request 1+9+12,
  memory/cold retrieval and bounded flight occupancy. Native instrumentation
  costs remain asymmetric and explicit; no formal SLA or architectural superiority
  is inferred from a hosted sample. Exact durable-publication linearization is
  still not the existing after-publication COMMIT_DURABLE marker.

## Full-gate follow-up

The first whole-repository `clean build` stopped after 24m45s with one failure
among 198 integration tests. `SnapshotAcceptanceTest` passed `-1` to
`ClusterHarness.server` before its initial Group C request: the fixture reread
Leader identity after an earlier successful wait. The bounded helper now returns
the same unique-Leader observation that satisfied its wait. It does not retry
accepted writes, change election configuration, or remove snapshot/history/Group
isolation assertions. All seven snapshot acceptance tests passed in the targeted
follow-up. The full gate is being repeated; the initial failure remains evidence.

The final harness retains every fixed-work intent, preserves the original timed
entrypoint, and records explicit fixed warmup/work counts. Both native diagnostic
fixtures passed complete 128-request correlation and the full storage/window/
retrieval validators. Standard correctness-test JRaft signal outputs now go below
`build/test-native-logs`; timed children retain separate native-log rejection.
This routing does not disable diagnostic-interference validation.

The bounded Actions runner also supports an explicit request-file push on this
test branch because the current environment has SSH access but no usable HTTPS
workflow-dispatch credential. Both the immutable request path and the exact
`test(benchmark): dispatch bounded five-change experiment` commit prefix are
required. Ordinary source/report commits do not trigger timing. The request
asserts 99 cases, 4,200 seconds and no automatic retry. Manual dispatch remains
available via the existing quick workflow's `normal-five` profile.

Second full build: FAIL after 25m22s, 198 integration tests / two failures.
The SBE client failed before request execution with Aeron UDP reply listener
`127.0.0.1:52483` already in use. Its fixture now uses the existing reserved
non-ephemeral listener range; production Client reply allocation is unchanged.
The three-Group snapshot test reached its final convergence check and timed out.
This is distinct from the earlier invalid Leader index and is not yet attributed
to environment or dismissed. It now retains all three Replica views and business
histories on failure and repeats five times for targeted diagnosis. The individual
phase checks above do not constitute a green whole-repository gate.

Remote evidence access: the GitHub connector transport failed, no HTTPS Git
credential was available, and in-app GitHub navigation failed. SSH read access to
the test branch was verified at 52f3728. The user requested completing executable
work and retaining the access blocker. No timed run has been triggered while the
local correctness gate is failing.

Five-repeat snapshot diagnosis reproduced two convergence failures. In both,
all replicas in Group A reported committed log progress but business history was
empty; Groups B and C matched expected histories. Inspection found that the setup
helper treated `HyperRaftServer.append` plus `appliedIndex >= returned.index` as a
business receipt. That API explicitly returns only local durability; replacement
of an uncommitted position during election makes the index threshold ambiguous.
The helper now uses real typed Client completion after Apply, with retries NONE
and a reserved reply listener. All final snapshot/history assertions remain,
including five repetitions and detailed failure states. This strengthens the
identity of setup success; follow-up execution must determine whether the
convergence failure persists with the correct success boundary.

The corrected Client boundary exposed UNKNOWN_OUTCOME during initial Group A
startup instead of silently treating another applied index as business success.
Fixture readiness now waits for all active replicas to agree on the Leader epoch
and receive its committed current-term prefix before setup writes. The bounded
wait, no-retry policy and fault-stage assertions remain unchanged. The resulting
five-repeat snapshot / membership-snapshot / SBE targeted run passed in 1m11s.
No production runtime change was needed for these fixture corrections. A final
full build is required; earlier failed builds are retained separately.

The five repetitions now execute inside the original mapped test method so the
existing gate generator sees one unambiguous method outcome. A short full-build
attempt was explicitly cancelled before completion to correct the JUnit display
mapping; no leftover integration JVMs remained. No repetition or assertion was
removed. The final all-module command uses `--continue` to retain every module's
verification evidence even if another failure occurs.

The final `--continue` build also exposed a distinct unresolved failure in
`FaultRaftAcceptanceTest#distinctGroupLeadersAndGroupScopedFailoverStayIsolated`,
at the assertion that Group C retains node 2 as its unique Leader after isolating
Group A: expected node 2, observed node 1. All 198 integration cases completed,
with this one failure. The existing trace does not establish whether the change
occurred during setup or after fault injection. This is not the corrected snapshot setup case. Its assertions and
production election settings have not been relaxed. The available assertion does
not establish whether scheduling, a transition observation, or a production
regression caused the failure; attribution remains UNKNOWN. No timed dispatch
is permitted while this full-suite gate is red.

The prepared Actions workflow now runs the whole build and all 153 inventory
mappings before timing, rather than only the directly changed modules. Gate
output goes into the artifact directory without dirtying the measured checkout.
This workflow change has been YAML-parsed locally; remote execution remains
NOT_VERIFIED. A read-only thread snapshot was taken during the local correctness
suite to confirm progress; this suite is not a performance measurement.

## Final local outcome

Final command: `JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem
./gradlew -PincludeBenchmark=true build :hyperraft-benchmark:normalStageTest
:hyperraft-benchmark:installDist --continue --console=plain`.

Result: FAIL in 21m17s, 20 tasks executed and 63 UP-TO-DATE. Standard JUnit:
759 tests, one failure, zero errors and four skipped. Integration: 198 tests,
one failure. Explicit probes separately: six passed. Gate mapping: 152/153 PASS,
one FAIL (`HR-MULTI-005`), zero MISSING_TEST/MISCLASSIFIED. Python analysis:
79 passed; gate generator: six passed. Markdown/link validation: 284 documents,
1,446 local links, 67 Mermaid blocks, zero source/link errors; this is not a
claim of browser-rendering all diagrams.

The five implementation commits remain local. Subsequent fixture, harness,
workflow and report changes are left uncommitted under the repository's failed
verification exception. No task push, merge, tag, release, deployment or new timed
Benchmark occurred. SSH access does not remove the separate GitHub read blocker.
No current speedup or regression percentage is established.

[Local evidence](../benchmark/evidence/2026-10-31-five-changes/local/README.md)
includes final JUnit, each retained failure attempt, logs, counts, the failed gate
mapping and the compressed archive hash. [Chinese status report](../benchmark/analysis/2026-10-31-five-changes/implementation-validation.zh-CN.md)
and [English status report](../benchmark/analysis/2026-10-31-five-changes/implementation-validation.en.md)
preserve the same verification boundary.

## 2026-11-04 continuation

The new before-injection assertion reproduced the leader mismatch before Group A
isolation. The fixture now requires all replicas to acknowledge the preferred
leader's committed current-term prefix before removing startup vote restrictions.
Both pre-injection and post-isolation assertions remain; the whole scenario runs
five times with fresh state. Production settings and semantics are unchanged.
This confirms a setup-premise failure in the new reproduction; it does not
retroactively establish the exact transition time in the October 31 trace.

Corrected full incremental build PASS (21m39s), 759 standard tests / 0 failures /
4 skipped, including 198 integration tests; six explicit probes separately pass.
All 153 gates pass. Earlier clean-start diagnostic run was cancelled after the
new reproduction; its failure evidence remains. No new production responsibility,
mutable state or pattern was introduced. Existing fixture facade and diagnostics
are reused. GitHub CLI repository/Actions access is verified after user login.
Benchmark remains NOT_RUN until the bounded workflow dispatch.

[Continuation evidence](../benchmark/evidence/2026-11-04-five-changes/README.md).

## Completed hosted Benchmark verification — 2026-11-04

Actions run 41851409581 at dccd501 completed successfully. Candidate correctness,
all historical-runtime compatibility fixtures, 99/99 measurements, independent
raw revalidation and bilingual report generation passed. Measurement step took
1,454 seconds (runner loop 1,429.14 seconds). The 75,681,088-byte artifact matches
GitHub SHA-256 f230a5770232723d4e8166b74e86475fff00ae064a5607bcc8c6398f2c24a2f9.
Local raw revalidation passed and reproduced all five generated files byte for
byte. Both SVG charts were visually inspected; final Markdown adds run-specific
interpretation after that reproduction check. No measurement was retried.

Validation PASS is not universal optimization acceptance: SHARED history gives
the clearest gains, while early ACK, window size and owner continuation show
workload/tail tradeoffs. Final default-window HyperRaft Mean falls 60.32%/78.86%
versus its old COPY baseline, but remains 2.23/2.97 times JRaft SHARED Mean in
the empty/preloaded-history cells. The main diagnostic gaps remain stages 9 and
1; no dedicated-hardware capacity or architectural-superiority claim is made.

[Chinese final report](../benchmark/analysis/2026-11-04-five-changes/final-report.zh-CN.md),
[English final report](../benchmark/analysis/2026-11-04-five-changes/final-report.en.md),
and [remote verification](../benchmark/evidence/2026-11-04-five-changes/remote/verification.json).
