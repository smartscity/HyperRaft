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
