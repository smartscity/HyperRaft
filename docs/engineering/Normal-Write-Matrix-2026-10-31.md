# Normal-write fixed-work matrix: Phase F design

Status: COMPLETE; local and remote correctness PASS. [Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462) and full raw revalidation PASS; performance objectives PARTIALLY_MET. See the [bilingual final review](../benchmark/analysis/2026-10-31-normal-write-optimization/final-report.zh-CN.md) for retained gains and unresolved tail regressions. Phase C was
reverted and D/E retained existing runtime ownership, as recorded in [the staged plan](Normal-Write-Optimization-2026-10-31.md).
This is the user's authorized A–F investigation, not a new production capability.

## Measurement contract and bounded budget

Use original d301fd779fdf8e6f6a351de2ec889f8811866240 and the final retained runtime,
with one candidate benchmark JAR and identical external dependency hashes. Three
native durable replicas share one JVM on one hosted runner. Embedded ingress waits
for committed Leader application and the matching successful business result.
Native storage representations differ; neither engine's persistence is weakened.
No retries, dropped tails, early-success substitution or hidden overload.

One explicitly dispatched hosted job, maximum 110 minutes. It first runs the
existing 18-case original/final/JRaft diagnostic (900-second case budget), then
the fixed-work and storage-only experiments (combined 3,600-second case budget,
120 seconds per child). Remaining job time covers builds, correctness, provenance
and artifact upload. Stop on the first invalid sample; retain partial output. No
automatic timing repeat, merge, tag, release or deployment.

The diagnostic supplies the final twelve-stage original/final/JRaft diagrams on
one host. The fixed-work matrix runs without Java agent/JFR; its results must not
be subtracted from instrumented results to claim optimization. Both main engines
retain existing physical-observation configuration; missing native JRaft internal
force/read/queue metrics remain N/A. No asynchronous profiler is enabled.

## Scenario cells

Defaults: one Group, 29-byte request, HyperRaft append ceiling 32 entries / 48 KiB,
zero extra batch wait, 64 aggregate inflight, 4,096 requests per Group, empty
initial measured history. A separate fleet warms the JVM with 512 requests per
Group at the same payload; its state never enters the measured fleet.

| Cell | Change from defaults | Intended comparison |
|---|---|---|
| inflight-1 | 1 inflight | Low concurrency |
| inflight-16 | 16 inflight | Moderate concurrency |
| inflight-64 | Default | Reference cell |
| inflight-128 | 128 inflight | Bounded high concurrency |
| payload-4096 | 4,096-byte request | Payload sensitivity |
| payload-32768 | 32,768-byte request | Payload/cache working-set pressure |
| append-1 | HyperRaft append ceiling 1 | Existing batching ablation, not a new tuning default |
| groups-4 | Four Groups on the same three nodes/listeners | 4,096 requests per Group; 16,384 total |
| history-4096 | Preload exactly 4,096 requests per Group | Measured history 4,097–8,192 |
| arrival-250 | 250 intents/s, 4,096 intents, pending bound 128 | Steady offered input for about 16.4 s |
| arrival-1500 | 1,500 intents/s, 8,192 intents, pending bound 128 | Higher offered input for about 5.5 s |
| arrival-5000 | 5,000 intents/s, 8,192 intents, pending bound 128 | Short overload burst, not a steady capacity claim |

Each cell has three balanced Latin-square rounds: B/C/J, C/J/B, J/B/C. Thus 108
normal samples, three per engine per cell. Keep each distribution, pooled raw
quantiles and sample range/CV; never average quantiles into a pooled percentile.
For 4,096 completions P99.9 has roughly four tail observations: no precise tail SLA
or independence-adjusted confidence interval is implied by three trials.

All variants receive the same per-Group transfer order and exact work/history in
a fixed-work cell. In fixed-arrival cells, retain every intended timestamp and
pre-admission driver drop. Drops are not server rejections. A submitted future failure is retained with its
exception and makes the sample INVALID; the driver does not pretend every native
exception proves pre-admission rejection or accepted execution. Any differing accepted
history makes latency ranking NOT_COMPARABLE; overload remains a valid reported
outcome, while engine failure, history mismatch or provenance loss is INVALID.
Constant input does not make this growing receipt/outbox state stationary.

HyperRaft/JRaft batching ceilings are different mechanisms. Record native options
and actual available observations, not an invented equal WAL batch size. The
32 KiB payload cell intentionally exceeds the cache's 1 MiB payload working set
at 64 inflight. Four Groups use shared node lifetimes, not four independent fleets.

## Objects, ownership and patterns

| Owner | Invariant and lifetime | Pattern decision |
|---|---|---|
| Immutable matrix scenario | Validated Group/payload/work/history/arrival bounds | Value Object; reject invalid combinations before startup |
| Account payload codec | Same 29-byte command header, exact-size zero padding and result delegation | CommandCodec Decorator; no production codec/wire change |
| HyperRaft normal lane | Per-Group expected term, at most 256 pending receipts, commit/apply success | Extract existing adapter behavior; no separate worker |
| Native account replica | One JRaft Group service/FSM and durable directory | Adapter; listener belongs to node |
| Native account node | One RPC listener and finite Group replicas; attempt all cleanup | Scoped resource owner/Composite, matching existing counter ownership |
| Matrix fleet | Three nodes and Group lanes; exact replica/history verification | Factory selects two native adapters; orchestration only |
| Fixed account driver | Bounded pending/intents, schedule, outcomes, all raw latencies | Caller-driven state owner; injectable clock for deterministic regressions |
| Resource snapshot | Explicitly scoped CPU/allocation/GC/OS counters | Immutable observation; unsupported values remain UNKNOWN |
| Matrix case/runner | Warmup/preload/measure/verify/export, subprocess budget and provenance | Reuse existing reporter/process/manifest functions |

The existing HyperRaft single-Group normal adapter delegates extracted normal-lane
behavior, preserving its future boundary. JRaft account listener and replica
ownership follows the already-tested Counter node/replica separation; NORMAL and
PRECOMPUTED behavior continue to use the existing lane. No runtime owner gains
metrics state, collections, thread/pool, public API, protocol type or disk format.
No generic manager/context or configurable protocol hierarchy is introduced.

Business request IDs remain contiguous per Group, starting after exact preload.
A separate intention ID records fixed-arrival drops without leaving business-ID
holes. The driver checks result identity/status and then verifies every replica's
balances, versions, receipts, outbox, calculation placement and committed count.
A failed/timed-out accepted request is never retried or silently removed.

The codec decorator only pads benchmark Request commands. Both engines decode the
same bytes, including Leader FSM execution. The original 29-byte encoding remains
identical; malformed size/padding fails. Business state and result semantics stay
unchanged. Snapshot/business formats remain owned by the existing account codec.

## Resources and cache-cold experiment

Measured-window process CPU, total thread allocation bytes, GC count/time and Linux
process I/O deltas bracket the driver. Enable allocation observation before setup;
unsupported or nonmonotonic counters are UNKNOWN. Process totals include three
replicas and the driver, not just the Leader. Preserve raw before/after snapshots.
Capture HyperRaft physical metrics outside timing; three sequential HTTP scrapes
are non-atomic bracketing observations, not exact simultaneous driver boundaries.
Distinguish cumulative lifetime
counts, measured deltas, gauges and maximum sampled driver pending count.

GNU time -v may record whole-JVM-lifetime CPU, RSS and voluntary/involuntary context
switches. Those include startup/warmup/preload/verification/export and are never
mislabelled measured-window process context switches. /proc/self/status alone is
not process-wide JVM context-switch evidence. CPU/off-CPU flame graphs remain
NOT_MEASURED without a safe matched sampling source.

Separately compare B/C FileLogStorage reads: identical durable 128-entry working
set, reopen with empty derived cache, first 128 reads and subsequent 8,192 warm
reads, verifying every identity. Three B/C/C/B rounds give twelve storage-only
samples, with the common explicit read probe. Count segment calls/bytes and retain
all read latencies. This is cache-cold, not page-cache-evicted or power-cold device
I/O, and is not consensus throughput. First-read versus repeated-read timings also
include JVM warmup effects; compare both runtimes and segment-call evidence rather
than attributing the entire cold/warm time difference to cache alone. JRaft equivalent: N/A. Alternative weaker
persistence modes: NOT_RUN; no unsupported mode is invented for matrix symmetry.

## Verification before timing

Test malformed padding, exact request identity, fixed-work completion accounting,
arrival scheduling/drop distinction, bounded pending, failure propagation and
cleanup. Native fixtures must cover both engines, four shared Groups, large
payloads, exact preload/history and replica agreement without timing claims.
Re-run old account/precompute and native timeline tests after adapter extraction.
Use the full already-verified retained runtime/fault suite plus relevant fresh
benchmark build/integration checks; identify exact snapshots and skipped tests.

Before accepting results, verify clean source before/after, common harness and
external hashes, fixed scenario order/count, environment equality, native-dump
absence, child exit, raw-row accounting, result/history/replica checks and artifact
hashes. Recompute summaries from retained raw evidence locally. Do not promote a
green workflow or a partially measured matrix into performance acceptance.

## Implementation and architecture review

The implemented benchmark ownership follows the design table. `HyperRaftNormalLane`
now owns the existing committed-Apply receipt boundary for both the single-Group
adapter and the matrix. `JraftAccountReplica` owns native Group/FSM/storage while
`JraftAccountNode` owns its shared listener and attempts every Group cleanup. The
existing normal and precomputed single-Group regressions remain applicable.
`MatrixAccountFleet` is a narrow native Adapter/Factory; `AccountPayloadCodec` is
an immutable Decorator. Scenario and resource observations carry no protocol
state. No production owner, module, wire format, persistence format, public core
API, per-Group application executor or worker is added.

The driver bounds live pending work at 128 globally and raw evidence at 32,768
intentions per sample. Immutable per-Group histories remain below the existing
65,536-receipt bound. It retains scheduled, issued and completed times, including
numeric -1 for an unissued intention. Explicit raw maps preserve that sentinel
instead of using the legacy report serializer's -1-to-UNKNOWN conversion. Invalid
identity, time ordering, missing tails, source/binary drift, native dumps or changed
accepted histories cannot silently become a winning latency result.

Architecture Review: PASS for this bounded benchmark implementation; production
main sources remain byte-identical to retained 5e10100. State/Strategy are not
introduced for scheduling or durability: no new production state machine exists.
Builder is unnecessary for the validated finite scenario value. Composite node
lifecycle and codec decoration have concrete ownership duties rather than a new
generic benchmarking framework. The first extraction's zero-timeout regression
was corrected before timing. [Local verification and exact scope](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-f-local/README.md)
records the full adapter suite, final affected checks and native raw-export checks.

The `normal-matrix` Actions profile implements the bounded job above. It builds
both clean runtime checkouts, verifies native correctness, preserves source/JAR
hashes, runs the final eighteen diagnostics and then the 120 normal/storage-only
samples serially. Every child has a hard deadline; failure retains partial evidence
and stops. No automatic timing retry is configured. Phase F completed as Actions
41187550462 at 83c9c06; the full ZIP SHA256, both raw manifests, all eighteen
diagnostics and all 120 matrix samples passed local revalidation. Performance
objectives are PARTIALLY_MET: default fixed-work gains coexist with a consistent
history-growth P99 regression and no clear large-payload mean benefit. See the
[final evidence and limitations](../benchmark/evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/README.md).
