# First-send waiting: measured decomposition before optimization

The user authorizes splitting and validating the unexplained local-I/O-complete
→first-send interval. This task adds opt-in benchmark diagnostics, exact offline
correlation, native correctness fixtures, one bounded hosted comparison and
preserved bilingual twelve-position reports. It does not optimize Raft behavior
or change success, persistence, wire or public API contracts.

Owning design: Runtime/Replica and Replication/Leader. Existing measured source
0f960e4 has autonomous storage (04344a6 adds the later report); prior run 42376878427 observed 5.865 ms after
local I/O before first send, but did not identify its internal components.

## Ownership and patterns

| Object | Responsibility / state | Pattern decision |
|---|---|---|
| SendPathStageAgent | Opt-in method-entry/exit interception for the pinned runtime and JRaft | Reuse Interceptor/Adapter; no argument, return or protocol mutation |
| SendPathProbe | Bounded per-call scalar JFR events; read-only owner-thread window snapshots | Observer/Value Object; no retained requests, payloads, timers, executors or per-Group maps |
| Offline reducer | Associate first-send peer, window state, owner work and preparation intervals; reject missing/ambiguous coverage | Reuse existing interval/indexed adapters; no new runtime State/Strategy/Factory |
| Existing benchmark runner | Clean source/binary/environment receipts, fixed requests, three rounds, no automatic retry | Reuse execution pipeline |

Core classes gain no fields or dependencies. Reflection reads only fields on the
protocol owner; no diagnostic call invokes a protocol mutation to discover state.
Source-specific snapshot logic is checked against actual gate return events.
Failures emit an invalidating diagnostic fact; suppression must not turn missing
observations into measured zero. JFR retains at most 256 MiB and export at most
2,000,000 events; truncation, incomplete identities or failures invalidate results.

## Measurement contract

Keep the original accepted/SENT/ACK boundaries. Add owner-step and subtask spans,
send-queue offer/poll, window snapshots at actual changes, memory/cold preparation,
message construction and channel publication. Identify first-SENT peer by the
same-owner enclosing/preceding publication and immutable index range. Snapshot
capacity includes request/byte bounds, deferred durable ACKs, and next index.
Never label a window occupied by the request being sent as blocking that request.

Partition each request's observed [max(accepted, local durable), first SENT]
window into nonoverlapping positions. Retain requests sent before durability as
zero post-durability wait, and report their count separately. Use explicit priority
for overlapping constraints: earlier-flight/deferred-ACK blocking, preparation,
publication, owner receipt/inbox work, other owner execution and outside-owner
waiting. Also provide independent overlaps and queue-state labels so the reader
can see concurrent constraints rather than mistake an accounting priority for
exclusive causation. When an earlier flight blocks W1, associate its actual
peer/request ID with follower receipt, storage start/end, ACK publication and
leader consumption. Reject ambiguous retries; do not substitute the fastest
follower. The ACK-to-window-observation boundary is reported separately.
Pending/ready is not evidence of why the OS did not run a
thread; park/GC/monitor evidence remains separately qualified.

JRaft gets peer-tagged send preparation/publication and log-manager/read spans.
Compare original twelve positions and pre-send totals on identical workloads;
engine-specific internal boundaries remain labeled. Do not invent a JRaft
protocol-owner queue or equate a disk-overlap window with pure I/O service.

## Validation and declared hosted budget

Before timing: real native H/J 128-request fixtures with the new agent, failure
and identity/interval reducer tests, benchmark compilation/tests, and offline
coverage validation. Ordinary tests keep probes disabled. Confirm runtime source
unchanged and no new worker/pool/owned state. Include the existing full correctness
build on Actions before measurements.

18 samples: HyperRaft and JRaft W1, three ordered rounds each for empty-history
and 4096-preloaded probe-free workloads (4096 measured requests), plus deep
stage diagnostics (2048 measured requests). Each starts a separate 512-request
warmup fleet. Same 64 inflight, 29-byte commands, shared account history,
32-entry/49152-byte limits, aligned JRaft pipeline/sync/syncMeta and Disruptor4096.
Expected timed work 5–10 minutes; hard budget 1200 seconds, 120-second child
bound, workflow bound 90 minutes including clean correctness build. No automatic
timed retries. This is diagnosis, not a performance adoption test or formal SLA.
New probe overhead can perturb scheduling; do not subtract the old 5.865 ms from
the new diagnostic mean as an optimization effect. Report all repeated samples,
probe-free E2E separately, source/binary stability and raw artifact hashes.

## Local implementation review and validation

- Architecture/ownership review: PASS. Changes stay in the Benchmark module and
  offline tooling; Runtime/Core/Storage production sources are unchanged.
- Pattern review: PASS. Interceptor/Observer and existing runner adapters fit;
  no new thread, executor, protocol state, persistence format or public API.
- Java 21 benchmark tests: 82 discovered, 0 failures, 4 opt-in skips. The separate
  native task executes 6 tests with 0 failures/skips, including both real engines.
- Final native task and installDist: PASS (1m15s); benchmark test task previously
  PASS (8m51s including native/build tasks). Local full clean build: NOT RUN;
  Actions requires one before measurement.
- Offline native validation: PASS, both engines 128/128, including the original
  twelve-position identities and deep first-send/window checks.
- Python regression suite: 114 PASS, including overlap accounting, own-flight
  exclusion, missing-state rejection and earlier-flight substeps.
- Hosted measurement: NOT RUN at implementation commit; the dated evidence/report
  directory will record its final status. Local fixture timings are not results.

## ACK-boundary follow-up driven by preserved evidence

Reanalysis of the original 42376878427 traces retains all 6144 candidate W1
requests. Its unchanged 5.865124 ms post-I/O window contains 2.952096 ms while
an earlier RPC's ACK is published but not yet consumed, 0.911222 ms in that
earlier RPC's follower persistence, and 1.641117 ms outside identified earlier
flights. These are intersections with the current request window, not full RPC
latencies or independent resource service times. This justifies measuring the
ACK delivery boundary rather than assuming all delay is follower disk service.

The first new run, 42446672268 at c3dd7f1, completed successfully: cancellation
was not executed because the old CLI was absent and its download encountered a
TLS failure; timing began meanwhile. Preserve this complete 18-case run. It is
not discarded, retried or mixed with the following diagnostic population.

The supplemental profile runs six diagnostic samples only (H/J W1, three rounds,
2048 requests each; 12288 total), with a 600-second hard measurement bound and
no timed retry. Probe-free E2E remains in the first run and is explicitly labeled
with that run/runner/source. Do not compare probe overhead across runners.

New benchmark-only scalar events record ACK entry into ReplicaRuntime, entry/exit
of the synchronized ReplicaInbox admission, and owner-side ReplicaProtocol
handling. Associate immutable source peer/request ID, require one accepted
observation at each boundary, clip early arrivals to the existing ACK_SENT
marker, and reject missing/duplicate identities. Split queued-ACK time by actual
owner work or outside-step time; outside-step still does not prove an OS cause.
No payload reads, extra protocol calls or cross-thread mutable snapshots are added.

Supplemental validation reuses the successful full correctness run only after
checking its exact source/conclusion and unchanged non-Benchmark modules/build
inputs. Fresh remote Java 21 native H/J fixtures and Python checks cover all new
observers/reducers before timing. Local native+installDist PASS (1m14s), both
engines 128/128 complete ACK-aware correlations; 123 Python tests PASS.

## Final execution and review

- First Actions run 42446672268: COMPLETE/SUCCESS, 18 cases, 61440 requests,
  296.703 seconds measured orchestration, full clean correctness and 153 gates.
- ACK supplement 42448485428: COMPLETE/SUCCESS, six cases, 12288 requests,
  fresh native/reducer checks and explicitly inherited unchanged-production gates.
- Both artifacts downloaded and checked against GitHub SHA-256 digests; both
  independently reduced without dropping requests. Old report hashes preserved.
- Supplemental post-durability wait: H 4.657 ms, J 0.933 ms. H includes 0.944 ms
  before earlier ACK delivery, 0.958 ms with that ACK queued, 0.080 ms admission,
  0.137 ms handling, and 0.509 ms earlier-follower persistence. These are observed
  intersections, not independent hardware service costs or removable speedups.
- Architecture/pattern final review: PASS. Protocol/storage ownership, successful
  completion, durable-before-ACK and bounded-resource contracts unchanged.
- Optimization/adoption: NOT RUN / NOT_EVALUATED; this is a diagnostic delivery.

Final bilingual twelve-position report, source comparison, per-request traces,
localized diagrams and validation: [2026-11-08 report](../benchmark/analysis/2026-11-08-send-path/README.md).
