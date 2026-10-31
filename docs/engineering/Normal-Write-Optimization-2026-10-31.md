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
| B | Bounded log-owner recent entries and safe Apply retrieval | DESIGN_REVIEWED; implementation next | Evidence required |
| C | Pre-send waiting, peer flow control and replication scheduling | NOT_RUN | Evidence required |
| D | Commit publication and WAL lifecycle, preserving recovery | NOT_RUN | Evidence required |
| E | Admission/owner scheduling | NOT_RUN | Evidence required |
| F | Cross-scenario correctness, repeated comparisons, final report | NOT_RUN | Evidence required |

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
The full local clean correctness build was started on unchanged production code;
its final result is pending and must not be inferred from these diagnostic gates.

This phase establishes a new within-run diagnostic reference, not strict
reproduction of the original hardware or a dedicated capacity baseline. Every
candidate still requires previous/candidate controls on the same runner.
