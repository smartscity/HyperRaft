# Normal-write optimization: staged execution and evidence

## Authorization and immutable constraints

The user's 2026-10-31 implementation request authorizes sequential Phase A–F:
code-path audit, reproducible baseline, bounded Apply/log-read optimization,
replication/admission/storage investigation, correctness tests, repeated timed
comparisons on GitHub Actions, per-phase retain/revert decisions and a Chinese
final report. This explicitly supersedes earlier one-run/no-repeat restrictions
for this task. Existing test-branch Actions delivery is reused; no merge, tag,
release, deployment, weakened durability or hidden contract change is included.

The reference is source `d301fd779fdf8e6f6a351de2ec889f8811866240`, Actions
41167409525. It is a hosted diagnostic observation, not a formal capacity baseline.
Original reports, raw artifacts and the subsequent twelve-position review remain
immutable evidence. Unrelated RECORD/SBE worktree changes remain untouched.

Owning constraints: [log port](../05-Code-Level-Design/05-Storage/01-Log.md),
[format/recovery](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md),
[state/storage ownership](../05-Code-Level-Design/08-Runtime/03-State-Storage.md),
[freeze compatibility](v1.0-Architecture-Freeze-Review.md), and the mandatory
architecture constitution/design-pattern policy. No on-disk/wire/API contract
change is presumed; a proposed incompatible change gets its own design decision.

## Phase ledger

| Phase | Scope | State | Retain decision |
|---|---|---|---|
| A | Boundary audit, code/thread diagrams, original-condition repetitions | COMPLETE (hosted diagnostics) | No production optimization; original hardware not reproduced |
| B | Bounded log-owner recent entries and safe Apply retrieval | COMPLETE; final fixed-work scope and tail limits recorded in F | RETAIN bounded cache; final default fixed-work mean −18.40%, P99 −7.03%; history P99 and large-payload limits remain |
| C | Pre-send waiting, peer flow control and replication scheduling | COMPLETE: diagnosis and fair-scheduling trial verified | ROLLBACK scheduling; E2E improvement inconsistent and P99.9 regresses |
| D | Commit publication and WAL lifecycle, preserving recovery | REVIEW_COMPLETE; no new runtime candidate | Retain recovery/force/channel ownership; existing batch ablation completed in F |
| E | Admission/owner scheduling | REVIEW_COMPLETE; no new runtime candidate | Preserve bounds/shared workers; fixed-arrival controls completed in F |
| F | Cross-scenario correctness, repeated comparisons, final report | COMPLETE: Actions 41187550462 and full raw revalidation PASS | PARTIALLY_MET performance objectives; bilingual final report records gains and regressions |

No phase silently inherits a performance PASS from its predecessor. A failed or
noise-level experiment is retained as evidence but does not justify accumulating
an unproven implementation. Changes are committed separately after their relevant
correctness gates; measured hashes identify the exact candidate.

## Phase A measurement budget

Reproduce the original conditions before adding new measurement dimensions:
three repetitions of H/J/J/H on one hosted Ubuntu runner, three embedded replicas,
one Group, 64 inflight, one request per log entry, 1 GiB JVM heap, native durability
and committed Leader Apply completion. Each sample has a separate 5-second warmup
fleet and fresh 10-second measured fleet. Twelve measured samples, 180 seconds of
configured warmup/measurement, at most 300 seconds per four-case repetition and
a 20-minute job limit including builds, correctness fixtures, export and reporting.
Expected execution is 8–15 minutes; preserve partial data and stop on first failure.

Stage-only JFR excludes asynchronous sampling. Reject native diagnostic dumps,
failed processes, source drift, trace truncation, incomplete request correlation,
history/replica failures and missing or differing required environment fields.
Record each repetition and its distributions separately; summarize run-level
dispersion rather than averaging percentiles into a new percentile. A lower mean
without controlled workload/history and tail evidence is not acceptance.

Later phase comparisons must run previous and candidate sources with the same
harness/settings on the same runner, rotate order and repeat at least three times.
Each phase will state its exact scenario list, bounds and invalidation checks
before dispatch. No unbounded Cartesian-product matrix or automatic failed-run
restart is implied. Hosted results remain distinct from dedicated-machine capacity.

## Initial responsibility and pattern review

| Concern | Owner / boundary | Pattern decision |
|---|---|---|
| Repetition and provenance | Existing benchmark scripts and Actions workflow | Reuse orchestration pipeline; no second benchmark framework |
| Trace intervals / summaries | Existing offline correlator; separate repeated-run summary | Observer data and statistical reducer; no protocol metrics state |
| Recent immutable logs (candidate B) | Storage-local cohesive cache owner under FileLogStorage | Bounded cache/value ownership; no map added to Runtime |
| Group ordering | Existing ApplyGroup / CommittedApply / StateStripe | Reuse serial Command/coalescing model |
| Peer inflight and identity | Existing LeaderReplicationSession, subject to C audit | Evaluate cohesive inflight window owner before any expansion |
| Format / durable bounds | Existing DurableLogMetadata and segment owners | Preserve Adapter and atomic-publication contracts |

State/Strategy/Factory/Builder are not needed for the Phase A workflow extension.
Production ownership, lifecycle and failure arguments for each candidate will be
recorded before that candidate is implemented. Cache memory, entries, invalidation,
poisoning, close/reopen and snapshots must be explicit; persistence stays the
recovery source. No per-Group worker, unmanaged executor or unbounded queue.

## Required final evidence

Actual sequence, thread/queue and overlapping critical-path Mermaid diagrams;
twelve-position original/candidate/JRaft Mean/P50/P99 comparison; per-phase mean
waterfall with only measured values; code-to-mechanism-to-measurement arguments;
correctness/failure matrix and actual results; repeats and dispersion; explicit
unknown CPU/off-CPU/I/O/queue splits where probes are insufficient. Final report
must distinguish retained gains, rejected experiments, unresolved causes and
remaining hardware/workload constraints.

## Phase B candidate design (before implementation)

The first candidate targets only retrieval under `FileLogStorage`; it does not
change the Apply notification protocol or add a peer pipeline. The current
`CommittedApply` already coalesces one task per Group and `ApplyGroup` already
processes a bounded number of entries per task. Batch prefetch is a separate
candidate only if residual cold-read evidence warrants it: prefetching a full
batch must not starve sibling Groups or change failure/stop behavior.

### Ownership and bounds

Introduce one package-private `RecentLogEntries` owner per `FileLogStorage`
(replica directory uniquely identifies NodeId/GroupId). It owns immutable
`LogEntry` references indexed by LogIndex, FIFO insertion eviction, retained
payload-byte accounting and invalidation. Initial internal bound: 256 entries
and 1 MiB payload per replica; oversized records bypass the cache. Structural
memory is separately bounded by 256 map nodes/entry references; 1 MiB is not a
claim of exact JVM retained heap. Allocation is lazy. Total cache bound scales
with open replicas and must be reported for multi-Group trials.

No buffer pool or mutable byte view is introduced. `LogEntry` already owns a
constructor clone and returns defensive payload copies. Term/kind/payload remain
part of the same immutable identity. The cache never supplies recovery evidence;
reopen starts empty, and no file handle/thread/executor belongs to the cache.
Dropping the storage owner releases all cache references. No global registry.

### Concurrency and publication

All durable mutation operations retain the existing FileLogStorage monitor and
force/publication order. Cache operations use a separate short monitor; they
perform only bounded memory operations, never callbacks or I/O. Lock order is
FileLogStorage -> cache; a fast reader releases cache before taking FileLogStorage
on a miss, so the reverse nested order cannot occur.

Only retained **committed** entries may bypass the FileLogStorage monitor. A
reader captures the volatile metadata object, checks retained/committed bounds,
reads the immutable cache value, then validates the same metadata object identity
and healthy state before returning. This gives a point before any concurrent
metadata transition at which both bounds and identity are valid. A changed
metadata object or miss falls back to the original synchronized path; no spin.
Uncommitted reads always use the original monitor, but can reuse cached data once
inside it. Both single and all-hit contiguous range lookup preserve existing port
validation; partial hits fall back without exposing a partial result.

Append/replacement populate only after successful durable metadata publication.
Truncation invalidates the removed suffix before a replacement can reuse its
indices. Prefix compaction invalidates the removed prefix. Snapshot installation
clears the cache conservatively before changing the durable boundary. Mutation
failure preserves poisoning; no cache path may bypass a poisoned owner. Cache
mutation is not a durability acknowledgement. The authoritative metadata and
current committed identity prevent old term/index entries from crossing a
truncate/snapshot/recovery boundary.

### Pattern and safety review

This is a bounded cache with cohesive ownership, not protocol state, Strategy
selection or a new storage abstraction. FileLogStorage gains one owner reference;
its mutation algorithms and stable LogStorage interface stay intact. No wire,
persistent format, external setting, public API, executor or success boundary
changes. A cache miss retains the existing blocking storage behavior, so slow
cold storage remains a known limitation, not a hidden unbounded background queue.

Required deterministic tests: committed cache reads complete while append and
commit force are deliberately blocked; uncommitted/missing reads retain normal
serialization; eviction/oversized payload fallback; defensive ownership; suffix
replacement with same index/new term; matching/conflicting snapshot; compaction;
poisoned mutation; cold reopen; per-Group separation; existing process-kill tests
at WAL/metadata/directory boundaries. Runtime tests retain Apply order/failure,
leadership/quorum/stale ACK/backpressure/snapshot/multi-Group semantics.

Measure cache hit/miss, actual file reads/bytes, monitor wait, Apply batch/queue,
all twelve stages and end-to-end before deciding retention. Changes to diagnostic
advice are benchmark-owned and must be applied identically to baseline/candidate.
No gain is claimed from design or correctness tests alone.


## Phase A outcome

[Chinese code-path audit and repeated results](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-a.zh-CN.md),
[architecture screen](../benchmark/analysis/2026-10-31-normal-write-optimization/architecture-audit.md),
and [evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-a-41171731097/README.md).
Actions 41171731097 completed all twelve samples; source remained d301fd7.
Raw ZIP checksum, all raw manifests, complete request accounting, source identity,
recording interference checks and within-run environment match passed. The new
runner is EPYC 7763 rather than the original EPYC 9V74: numeric cross-run changes
are NOT_COMPARABLE, not an optimization. Fixed-work remote trace tests: 2 passed,
0 skipped; 128 requests per engine. Offline Python suite: 58 passed. Repository
Markdown links: 1,290 checked, no errors. Three new Mermaid diagrams rendered.

Pooled Mean/P50/P99 ms: HyperRaft 128.011/121.830/265.069 (29,982 requests),
JRaft 83.123/78.248/153.996 (46,105 requests). HyperRaft was slower in every sample
on both mean and P99. The earlier one-run P99 advantage is not a stable premise.
The local baseline build completed 198 integration tests with no failures or skips,
and the benchmark module completed 58 tests with 0 failures and 1 skipped opt-in
fixture. It was deliberately stopped before later compilation could mix candidate
test sources with old binaries; its overall status is CANCELLED, not clean-build
PASS. Candidate-wide verification must use a fresh build.

This phase establishes a new within-run diagnostic reference, not strict
reproduction of the original hardware or a dedicated capacity baseline. Every
candidate still requires previous/candidate controls on the same runner.


### Phase B diagnostic boundary

Benchmark-owned Byte Buddy advice observes LogSegment.readRange (record bytes and
call count), ApplyGroup.applyCommitted (actual applied index delta), CommittedApply
queue residence and cache evictions. A disabled flag installs no new advice. The
same candidate benchmark/agent JAR and JVM flags must run baseline and candidate
runtime JARs; source and every binary hash are retained separately. The baseline
has no cache class, so its eviction probe is absent rather than a fake hit rate.
Existing APPLY_READ spans supply the logical per-entry denominator; intersecting
SEGMENT_READ spans on the same thread identifies cold reads. OS/device IOPS and
page-cache misses are not inferred from Java readRange calls. Missing CPU/off-CPU
sampling remains UNKNOWN. New fixed-work tests prove probe transformation and a
cold-read/warm-hit/eviction sequence before timed comparison.


### Phase B comparison budget and decision boundary

After candidate correctness and clean-build verification, the `normal-compare`
workflow checks out original runtime d301fd7 and the committed candidate. Both run
with the candidate's identical benchmark/agent JAR first on the classpath; the
old benchmark JAR is excluded. All remaining runtime and dependency JAR hashes
are retained. External dependencies must match exactly, both source trees must
remain clean and unchanged, and runtime Git identities are checked separately
from the common harness identity. The source override is explicit evidence, not
an unreported claim that the old harness is being used.

One hosted runner executes three B/C/J/J/C/B rounds (18 fresh measured fleets).
Each sample uses the original separate 5-second warmup and 10-second measurement,
64 inflight, one Group, three replicas, 1 GiB heap, durable majority plus committed
Leader Apply success, and the same opt-in probes. Configured warmup/measure time
is 270 seconds; child lifetime at most 90 seconds; all measured cases together
at most 900 seconds; workflow at most 30 minutes including two builds, correctness
fixtures, export and artifact upload. Stop on first failure and retain partial
artifacts. No automatic retry hides a failed sample.

Retain/revert decisions inspect per-round and pooled mean/P50/P99, throughput,
full stage partitions, inferred Leader Apply cache hit rate, actual segment read
calls/record bytes, >=1ms monitor waits, coalesced-task queue residence and Apply
batch sizes. A task queue mean is not a per-request latency contribution. A
closed-loop throughput change is not proof of equal-arrival-rate latency gain;
fixed-history/arrival-rate checks belong to Phase F. Original-run and Phase A
hardware differences cannot supply an optimization delta.

### Phase B post-implementation ownership review

Reviewed both `FileLogStorage` fast paths against every mutation, including the
interval between durable metadata publication and cache population/invalidation.
A miss remains serialized; a committed hit must validate the captured immutable
metadata identity. Committed entries cannot be truncated/replaced below commit;
a new snapshot boundary excludes removed indices. The cache monitor never nests
the storage monitor, and no retained reference points into a mutable byte buffer.
Mutation poisoning is checked on entry and again before the independent return.
No durability/publication call was removed or reordered. Media corruption after
a successful durable write is still detected by cold/reopen validation; the
in-memory identity path is not a media-scrubbing operation.

The cache owns FIFO/accounting/invalidation; FileLogStorage gains one owner
reference. No new protocol state, worker, public setting or persistent format.
Existing StateStripe serial apply and CommittedApply coalescing remain intact.
Batch prefetch was deliberately not combined with this first candidate. The
1 MiB payload / 256 entry bound can evict the active window for large payloads;
that is a matrix dimension, not permission to increase the bound without evidence.

Offline attribution now explicitly handles an already-running Apply task seeing
new durable commit metadata before the owner returns its completion callback.
The repeated baseline contained five such requests. Commit-operation intervals
are intersected with each request's wait; the original signed ordering is
retained as callback-lag evidence. This prevents an incorrect serial diagram or
negative inferred wait. Original raw traces and twelve-stage measurements are
unchanged. [C–E candidate review](../benchmark/analysis/2026-10-31-normal-write-optimization/remaining-path-review.zh-CN.md)
records the next ownership/safety questions without implementing those phases.

### Phase B correctness outcome

Clean Java 21 build PASS in 25m 23s. Standard tasks: 723 reported tests, 0 failures
and errors, 2 skipped opt-in diagnostics; explicit normalStageTest: 3 passed,
0 skipped. Integration 198, Runtime 132, Storage 59 passed. All 153 current gates
passed (131 active, 22 architecture), MISSING_TEST 0. Offline Python 64 passed.
Both fixed-work timelines correlate 128/128 requests; the candidate Leader's
128 Apply reads all reuse immutable recent entries with no Segment read calls.
This is correctness/probe evidence, not a local timed benchmark.
[Evidence and exact commands](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-b-local/README.md).
Phase B retention remains undecided until the authorized Actions comparison.


### Phase B timed decision

Actions [41176102542](https://github.com/smartscity/HyperRaft/actions/runs/41176102542)
completed all 18 samples on one EPYC 9V45 runner. Original runtime d301fd7 and
candidate runtime 5e10100 used the identical candidate harness. The raw archive
SHA256, manifests, complete timelines, source/binary stability, dependencies,
recording interference and request/history accounting were revalidated locally.
Remote fixed-work tests: baseline 2, candidate 3, candidate storage 59; all passed.

Retain the bounded cache for subsequent phases: pooled mean 70.974 -> 64.160 ms,
P99 146.181 -> 126.715 ms; all six candidate means lie below all six original
means. Leader Apply segment reads fell from 54,990/54,990 logical reads to
0/60,285; >=1ms storage-monitor waits fell from 19,892.004 to 18.012 ms total.
Stage 12 improved 44.092 -> 31.623 ms, but stage 9 worsened 24.728 -> 29.222 ms,
admission P99 and ACK P99 worsened, and P99.9 remains 848.138 ms versus JRaft
151.670 ms. Preserve these regressions. This is not fixed-arrival or long-history
acceptance and not a cross-run gain from Phase A's different hardware.

[Chinese engineering and twelve-position review](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-b.zh-CN.md),
[bilingual data](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-b-data.en.md),
and [raw evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-b-41176102542/README.md)
record the retained change and outstanding C–F work. No C–F performance outcome
is inferred from this phase.

## Phase C diagnostic design (before implementation)

Phase B leaves accepted-to-first-send at 20.320 ms and stage 9 at 29.222 ms,
while dispatch after local durability and the first successful ACK averages
0.020 ms. This does not identify the single peer window as the sole cause.
Before a runtime candidate, extend only the opt-in common benchmark agent.
Runtime ownership and the one-flight contract remain unchanged for this audit.

| Observation | Owner / lifecycle | Pattern |
|---|---|---|
| Peer send opportunities, track/ACK/retry identities | New benchmark-only PeerReplicationProbe; scalar JFR facts; no protocol object retention | Observer / bytecode interceptor; cached reflection metadata only |
| Storage slot acceptance/completion and replication reads | New benchmark-only NormalReplicationStageAgent; call-scoped samples, no runtime fields | Reuse existing interceptor and NormalWriteProbe event |
| Waiting-window intersections and occupancy | Offline reducer; bounded by retained artifact, separate from live protocol | Reuse interval analysis; no runtime metrics maps |

Prepare observations record each effective peer's next/match index, current
inflight identity/range/bytes and whether the captured append plan offered data.
Track and ACK events retain term/request/peer identity; retry events distinguish
retransmission from new work. These are owner-thread snapshots, not mutable views.
Reflection access failures emit a diagnostic failure event and invalidate the
measurement rather than silently inventing zero occupancy. Cached reflection
metadata has class lifetime; it does not retain a server, Group or payload.

Storage slot timing spans submit entry to entry of a successful complete call;
the completion callback can submit a new operation, so exit-time pairing would
incorrectly overlap two slots. Completion events record the saved entry timestamp.
No event allocation is added on unsuccessful completion polls. Replication read
spans identify asynchronous cache-hit reads as well as segment misses.

Analysis is initially limited to the existing single-Group protocol. It matches
the Leader owner thread using existing RESERVED events; it must not silently
apply this identity to multi-Group traces. Storage-slot overlap shows a blocking
mechanism can be active during pre-send waiting; it is not a unique attribution
when peer progress/window constraints overlap. Window occupancy is measured over
the request admission-to-final-completion interval, with clipping and explicit
unmatched-boundary handling. Actual send counts/bytes and retry rate are separate
from configuration ceilings. Missing equivalent JRaft internal probes stay N/A.

Fixed-work native fixtures must prove prepare/track/ACK coverage, balanced storage
slots, read observations and 128 fully correlated successful requests before
any timed run. A same-runner diagnostic then reuses the documented 18-case,
three-round, 900-second case budget / 30-minute workflow envelope, unchanged
native durability and workload. This is a diagnosis with unchanged runtime,
not an additional optimization gain. There is no automatic retry after a failed
sample. A subsequent runtime candidate, if justified, gets its own design,
deterministic safety tests and previous/candidate comparison before retention.

No State/Strategy/Factory/Builder expansion belongs in the Raft runtime for these
observations. No public API, wire schema, persistent format, thread, executor,
peer state or queue behavior changes. Multiple-flight implementation remains
conditional on measured evidence and a cohesive bounded window design.

### Phase C diagnostic verification and review

Benchmark-owned interceptors and the offline slot/window reducer are implemented.
Native fixed-work tests passed (3/3, no skips); all 128 requests per engine
correlate. HyperRaft records 256 per-peer entry opportunities and complete tracked
coverage, balanced storage slots and actual replication reads. Four new offline
regressions distinguish callback-submit ordering, missing events, stale ACK/retry
identity and empty probes; all 68 Python tests passed. Benchmark module build
passed in 5m54s (59 tests, zero failures/errors, two opt-in skips). This is not a
new full repository clean build; production runtime sources remain unchanged.
[Raw local diagnostic evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-local/README.md).

Architecture/pattern review: reused benchmark-only bytecode Observer/interceptor
and JFR value events. Reflection caches hold class metadata only; offline maps
own reconstruction, not live Raft state. No runtime field, queue, branch, thread,
force, lifecycle or protocol invariant changed. The observed Session/Flow/Storage
sources match d301fd7, so both runtime sides expose the same instrumented shapes.
Post-I/O owner-return markers are bounded observations, not exact OS scheduler
measurements. Timed diagnosis still must pass complete raw coverage and provenance
before selecting any runtime candidate.

## Phase C candidate: fair replication-read opportunity

Diagnostic Actions 41179560531 completed eighteen cases. The full ZIP size and
SHA256 match the published artifact; strict local trace revalidation passed
for all eighteen cases, source/binary identities and gate coverage. Cache-runtime pre-send mean is
20.046 ms: 15.556 ms intersects APPEND storage slots, 1.547 COMMIT, 0.808 READ,
and 2.135 outside slots. Of two-peer entry preparation opportunities, 67.216%
find progress behind with no data request retained, 32.639% find both progress
behind and a retained request, and 0.145% directly offer the prepared append.
Per-peer data-flight occupancy is 36.4–45.8%. These are overlapping constraints,
not proof that all append-slot time is avoidable or pure device latency.

The source supplies a concrete starvation mechanism: `ReplicaAgent.step` tries
inbox work before `scheduleReplication`, and returns as soon as a new append
occupies the one storage slot. A continuously nonempty append mailbox can prevent
queued, ready catch-up reads from getting a turn even while the peer window is
empty. The next candidate changes only this scheduling order, before considering
multiple flights. A two-flight window adds sent/confirmed cursors, suffix
invalidation and response retirement complexity without addressing the observed
majority of idle-window opportunities; it is deferred, not declared ineffective.

### Object and pattern decision

`ReplicaAgent` already owns dispatcher execution order and lifecycle orchestration.
It will own one round-robin preference bit, initially ingress-first. After actual
inbox progress it gives the next eligible turn to queued replication; after actual
replication progress it gives the next turn to ingress. A failed replication
attempt does not consume the ingress opportunity. Existing read/heartbeat,
storage-completion, transfer, snapshot, membership and governance ordering stays
before this choice. Existing election fallback stays after inbox. Neither lane
can claim an unbounded series of preferred successful turns while the other is
ready; the inbox's own peer/append alternation remains unchanged.

| Pattern candidate | Decision | Reason |
|---|---|---|
| Policy Object / Strategy | No new collaborator in this bounded trial | No configurable algorithm variation or independent lifecycle; two-lane dispatch order is the existing Agent responsibility |
| State | No lifecycle expansion | One scheduling preference, not a new protocol or lifecycle state machine |
| Command / bounded mailbox | Reuse | Existing typed inbox, bounded append mailbox and deduplicated peer queue keep ownership |
| Adapter / Observer | Reuse benchmark interceptors | Runtime receives no metrics state or diagnostic API |
| Factory / Builder / Composite / Facade / Template / Chain / Decorator / Specification / Value Object | No new abstraction | Construction, protocol values, validation and subsystem composition do not change |

No new thread, worker, queue, public setting, API, format, force or success boundary.
No peer progress/window change. Storage still owns one operation; the owner still
waits for local durability before consuming ACKs. Higher-term messages can wait
behind at most one preferred replication operation, which is already possible
behind an admitted append; existing heartbeat/read progress remains ahead.
Replication reads may become smaller and more frequent, increasing follower
force/callback work and admission latency. This is a measured risk, not a promised
improvement. Snapshot/membership storage gates keep their existing precedence.

### Verification and timing decision

Add a deterministic real-owner fixture with controlled storage completion:
while new appends remain queued and a peer has acknowledged an earlier batch,
catch-up must send before draining the entire append backlog; accepted appends
must also keep progressing. Existing tests cover local-force-before-ACK, current
term/quorum, stale ACK/retry, shutdown, saturation, snapshot and recovery. Run the
runtime tests and the full clean build/integration/gate suite for this runtime
candidate, plus fixed-work probe tests and offline reducers.

Compare cache-runtime baseline 9942c13 against this sole runtime change using one
candidate harness, three B/C/J/J/C/B rounds and the same 900-second measurement /
30-minute workflow envelope. Both HyperRaft runtimes now contain RecentLogEntries:
record cache class presence from each hashed storage JAR and validate it explicitly
instead of assuming every BASELINE variant must perform a cold read. Preserve the
old cold-read guard for prior receipts and for any runtime without that class.
No diagnostics are removed to make the comparison pass.

Retain only if repeated end-to-end results support the change and ACK/admission
and high-percentile regressions are acceptable; pre-send improvement alone is
insufficient. Inspect actual send/append batches, slot categories, retry rate,
force observations and all twelve stages. Otherwise revert the scheduling trial
and retain its evidence before proceeding to Phase D.

### Phase C full-build interruption: native test ports

The first candidate clean build failed in `JraftMultiGroupTest` (five nodes,
two Groups) with `BindException: Address already in use` during listener startup.
This failure is preserved, not reported as a passing clean build. The test port
selector currently probes and closes every ephemeral socket before starting any
node. A later node's chosen port is therefore unreserved while earlier nodes
start outbound connections. The observed log does not identify which process
occupied the port; the selection/start race is confirmed in source, not a proven
attribution of this individual collision.

Repair only benchmark startup resource ownership: a bounded `BenchmarkTcpPorts`
owner retains up to five socket reservations and releases each immediately before
its listener is started. Both existing JRaft counter and account fleets reuse it.
The owner closes remaining reservations on success or partial failure. No retry,
port fallback after failure, extra worker, measurement omission or Raft setting
change. The final release/bind handoff cannot exclude a race with an external
process; any resulting failure still fails the run. Reservation sockets can accept
connection backlog during startup, so readiness/barrier validation remains required.

Pattern review: scoped resource owner / RAII and existing fleet composition; the
port lifetime cannot belong to an unowned primitive list. No Strategy or State
hierarchy is needed. Add a deterministic socket test showing that unreleased
ports cannot be rebound, releasing one leaves the others held, and close frees
all reservations. Re-run the failed native isolation suite, then the complete
clean build after this fixture repair. This is startup reliability, not a measured
HyperRaft performance optimization.


### Phase C diagnostic artifact and candidate checks

The [Chinese diagnostic](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-c-diagnostic.zh-CN.md)
and [English diagnostic](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-c-diagnostic.en.md)
retain all twelve positions, left/right slot-intersection figures, actual peer
occupancy and the candidate scheduling diagram. The full raw archive is locally
retained and SHA-verified; [evidence and frozen renderer](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/README.md)
reproduce the tables. Both language figures and Mermaid layout were visually
checked in the browser; 1,290 documentation links and SVG XML validation passed.

The isolated scheduling regression passes with the candidate and fails with the
old 9942c13 Agent at the ready-peer catch-up assertion. The old-source negative
control was restored automatically before subsequent builds. Offline Python:
69 passed, including explicit cache-baseline provenance and unchanged legacy
cold-read guards. This does not prove a latency gain.

After the native port repair, the port reservation test (1), JRaft multi-Group
suite (4), and explicit native fixed-work timeline tests (3) passed without skips
in 1m23s. The earlier full-build BindException and negative-control failure are
retained separately. The fresh full clean build passed in 24m50s: 725 standard tests, zero
failures/errors, two opt-in skips; the separate native timeline task passed all
three tests without skips. All 198 integration, 133 Runtime and 59 Storage tests
passed. The 153 mapped gates passed (131 ACTIVE, 22 ARCHITECTURE, zero missing).
Both native fixtures correlate 128/128 requests; replication gates cover both
peers with balanced storage slots and no UNKNOWN operation type.
[Retained local evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-local/README.md).
Candidate timed comparison remains NOT_RUN at this checkpoint.

### Phase C post-implementation architecture review

The scheduling change adds one owner-confined preference field to ReplicaAgent,
whose existing responsibility is dispatch order. It does not own peer progress,
log identity, queues, timers or diagnostics. The pre-inbox opportunity remains
behind read/heartbeat and all existing storage/snapshot/membership/governance
gates. A successful scheduled read hands preference back to ingress; a failed
attempt falls through. The existing late scheduling opportunity is retained.
One bounded read may precede an inbound higher-term message, just as one bounded
append could already do; term handling and durable completion remain authoritative.
Lifecycle transition rules, quorum, retry IDs and flight capacity are unchanged.
The existing inbox continues to alternate peer messages and append batches.

No existing core class gains three mutable fields, a new lifecycle state machine,
a cross-layer dependency, metrics counters or a new collection owner. The added
conditionals implement one two-lane round-robin order; Strategy/State were reviewed
and deliberately not introduced because there is no variable algorithm or protocol
state transition to delegate. This is orchestration in its natural owner rather
than an independent replication algorithm moved into Agent.

BenchmarkTcpPorts separately owns the new socket lifetime and closes all retained
reservations on ordinary and exceptional exit. Existing fleet orchestration owns
native nodes; no unmanaged worker or native protocol alteration is introduced.
The common harness reports each runtime's cache class presence tied to the hashed
storage JAR; legacy non-cache baseline validation remains strict. All observer
and interval reconstruction state stays outside production protocol objects.

Known trial risks remain smaller catch-up batches, extra read submissions,
Follower force frequency, altered admission waiting and ACK/P99 tails. Correctness
checks do not establish their performance outcome. Retention awaits the documented
same-runner experiment after full correctness and fixed-work trace validation.

## Phase C retention decision after Actions 41183719936

Trial7ee17c9 versus cache baseline9942c13 completed18same-runner samples. Full
archive SHA256,raw manifests,source/binaries,complete timelines and gate coverage
passed independent local revalidation. This EPYC7763 host differs from the earlier
EPYC9V45 job,so absolute cross-job differences are not optimization evidence.

Pre-send mean29.726→9.807ms validates the scheduling mechanism. E2E pooled mean
121.210→116.298ms does not establish consistent improvement: round sample-mean
changes−11.88%,+1.23%,+0.16%; P99.9 rises358.196→470.888ms. Admission and ACK
waiting regress. Earlier commit dispatch also moves the start of stage12,so its
11.020ms increase is not proof of11ms additional execution per Apply.

Decision: ROLLBACK only ReplicaAgent scheduling and the candidate-specific
fairness assertion; retain cache/probes/port reservations and the reproducible
trial commit. Peer occupancy rises to78.7–81.2%,while actual replication batches
shrink17.070→9.819. This exposes a possible next single-flight constraint,not
proof that multiple flights have no value. Do not stack additional protocol
complexity before equal-history/fixed-arrival controls establish the residual
critical path. More commits also do not mean more total Leader force: append
batches grow and total observed forces/request fall1.4725→1.1746.

[Chinese twelve-position review](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-c-scheduler.zh-CN.md) ·
[English review](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-c-scheduler.en.md) ·
[Complete raw/provenance/rollback evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/README.md).

Post-rollback Runtime132tests pass without failures/errors/skips; distribution
rebuild passes in2m13s. Production main sources outside benchmark are byte-identical
to the retained5e10100full-build snapshot. This targeted rollback check is not a
new whole-repository clean build. Candidate7ee17c9's full clean results and rejected
performance remain preserved. Bilingual SVGs were visually reviewed; no protocol
window,force,success semantics or resource bounds changed in the retained runtime.

## Phases D/E: review complete, no additional runtime change

[Chinese review](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-d-e.zh-CN.md)
and [English review](../benchmark/analysis/2026-10-31-normal-write-optimization/phase-d-e.en.md)
map the latest cache-baseline storage/slot evidence to recovery, batching, resource
lifetime and admission mechanisms. No unimplemented candidate gets performance
PASS. Preserve force/publication order, operation-scoped descriptors, safe cold
reads, shared workers and bounded admission. Existing batch ceilings and fixed
arrival behavior are tested in F; extra sleep, spinning, larger queues and
unproven channel/format changes are not retained. The independent C trial remains
rejected, with its better local metrics and worse tails both preserved.

## Phase F execution design

The [fixed-work matrix design](Normal-Write-Matrix-2026-10-31.md) defines ownership,
bounds, twelve cells, three balanced rounds, exact histories and all arrival
outcomes. One final original/cache/JRaft instrumented comparison supplies the
matched twelve-stage report; a separate probe-free matrix supplies fixed-work
controls. Both use one common harness. A single hosted job is bounded at110minutes,
with900seconds for the final diagnostic and3600seconds for matrix/storage-only
cases. Each matrix child is bounded at120seconds, and invalid samples stop without
automatic retry. No timing or implementation PASS is claimed by this design.

## Final Phase F outcome

[Chinese final review](../benchmark/analysis/2026-10-31-normal-write-optimization/final-report.zh-CN.md)
and [English final review](../benchmark/analysis/2026-10-31-normal-write-optimization/final-report.en.md)
retain all original reports, the reverted scheduling trial, and complete final
[raw-validation evidence](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/README.md).
Eighteen diagnostics, 108 normal matrix samples and 12 storage reads completed.
The cache improves default fixed-work Mean/P99, but history-preload P99 worsens
28.70% across all three rounds and 32 KiB has no clear mean benefit. The single
128-inflight pooled win over JRaft is not consistent in every round. No general
superiority or full tail-latency acceptance is claimed. No additional runtime
change, automatic timing repeat, merge, tag, release or deployment follows.
