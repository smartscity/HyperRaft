# First-round progress fix: overview and step comparison

**2× target: NOT_MET**. At concurrency 64, agent-free H E2E Mean must be ≤ half of J and P99 ≤ J; default and history workloads are judged separately.

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43551596129) · [Evidence](evidence.md) · [Source identity](report-source.json) · [Acceptance](acceptance.json)

Report HEAD: `6739eb622fac7f9d0dcf5053389494b4eb43dacb`; measured final source: `6739eb622fac7f9d0dcf5053389494b4eb43dacb`; current production/build match: `True`. Generation time, measured environment and analysis drift are retained in source identity/evidence.

| Checkpoint | Source |
|---|---|
| H_BEFORE | `def7971754b065af7724c43d8d5b6aa6120ac85b` |
| H_AFTER | `6739eb622fac7f9d0dcf5053389494b4eb43dacb` |

Before is the preceding final candidate. Only first-round progress accounting changes, including outer storage-receipt collection and first admission. Existing State optimization, turn-end replication batching, autonomous storage, accepted-memory replication and active result notification remain in both H versions; they are not new gains. Historical reports are preserved.

One Group and three replicas in one JVM on a shared Actions runner; identical account business and actual Apply results; concurrency 64, W1 per peer, maximum 32 entries/49,152 bytes. JRaft 1.4.1: applyBatch=32, pipeline=true, sync=true, syncMeta=true, Disruptor=4096. H uses Aeron, J Bolt/TCP; same-host results are not multi-host RTT or capacity SLA. There are 27 balanced sustained cases over three rotations, plus 12 independent cold first writes.

**Actual technology path.** JRaft uses its default `RocksDBLogStorage` with `sync=true` and `syncMeta=true`; the comparison does not rely on memory-only writes. HyperRaft uses real Aeron. This account path explicitly supplies `AccountCodec`, wrapped by `AccountPayloadCodec` for fixed workloads, rather than SBE account encoding. Outbound outer frames already use small-frame `tryClaim` and a bounded direct frame pool for larger frames. Inner `RaftPeerCodec` payload aggregation remains on the heap, and inbound delivery still copies into `byte[]`. End-to-end zero copy, zero allocation and zero GC are therefore not established; whole-JVM heap allocation totals cannot establish that GC delayed a particular request. See the [systemic source review](../../../engineering/Write-Path-Systemic-Review-2026-11-14.md) for call paths and evidence.

Cold atomic diagnostics now record ClassLoad at threshold 0 and verify actual recording settings and the stable-interval start. This proves checked type-loading timing, not all initialization. Earlier reports used a 100µs filter; cold observer cost differs and cannot be subtracted as a causal speedup. Agent-free E2E and sustained positions 1–12 retain their timing boundaries.

## Overview: agent-free E2E and resources

Each cell pools 3×4096 raw requests and recomputes quantiles; P99s are not averaged. A separate same-JVM fleet performs 512 warmups; the measured fleet is rebuilt, with 4096 prior requests for history. No Java agent/stage probes, but physical counters remain enabled. CPU/heap allocation include the driver, three replicas and background workers; direct/native/mmap allocation is UNKNOWN, not zero-GC proof.

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE: Before | 22.597 / 61.728 / 76.387 | 2637.4 | 0.730 | 19.490 | 6.000 / 136.000 |
| fixed-default | H_AFTER: First-round progress accounting | 21.881 / 61.226 / 69.910 | 2765.9 | 0.695 | 19.151 | 6.000 / 146.000 |
| fixed-default | JRAFT: JRaft 1.4.1 | 12.008 / 29.178 / 37.148 | 4971.1 | 0.393 | 15.771 | 6.000 / 71.000 |

**fixed-default: NOT_MET** — H/J Mean 1.822×; P99 2.098×. Target: Mean ≤ 6.004 ms; P99 ≤ 29.178 ms.

After − before: Mean -0.716 ms / -3.17%; P99 -0.502 ms / -0.81%. After − J: Mean +9.872 ms / +82.21%; P99 +32.048 ms / +109.84%.

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-history | H_BEFORE: Before | 14.883 / 26.638 / 31.620 | 4158.1 | 0.461 | 19.240 | 6.000 / 39.000 |
| fixed-history | H_AFTER: First-round progress accounting | 13.062 / 25.139 / 32.034 | 4671.3 | 0.407 | 19.231 | 6.000 / 41.000 |
| fixed-history | JRAFT: JRaft 1.4.1 | 7.927 / 15.990 / 20.492 | 7493.4 | 0.260 | 15.724 | 3.000 / 18.000 |

**fixed-history: NOT_MET** — H/J Mean 1.648×; P99 1.572×. Target: Mean ≤ 3.964 ms; P99 ≤ 15.990 ms.

After − before: Mean -1.820 ms / -12.23%; P99 -1.499 ms / -5.63%. After − J: Mean +5.135 ms / +64.77%; P99 +9.148 ms / +57.21%.

<!-- OWNER_TURN_MEASURED_REVIEW_BEGIN -->
### What actually changed in this run

**Admission was earlier; the first-send marker was essentially unchanged.** Position-1 Mean changes by -0.982 ms, while 9A waits 0.985 ms longer. The total is 18.085→18.088 ms (+0.002 ms): a movement between waiting locations, not automatically earlier transmission.

![Request start to first-send marker](waiting-shift.en.svg)

Within each variant, the same 6144 requests have `1=RESERVED−REQUEST.start` and `9A=first SENT−RESERVED`: contiguous means add, P99s do not. Before/after are different measured requests; J uses ACCEPT. This is neither agent-free E2E nor a causal-share calculation.

| Diagnostic position | H after Mean/P99 ms | J Mean/P99 ms | Current reading |
|---|---:|---:|---|
| 9A | 11.400 / 39.895 | 2.667 / 9.725 | Prioritize before-send waiting |
| 5 | 9.325 / 85.693 | 0.139 / 3.657 | Result delivery remains a large gap |
| 12 | 14.629 / 61.387 | 16.281 / 78.776 | This position has lower Mean/P99 than J |

For position 5, inspect notification-to-decision N3 (7.063 ms) and retired/enqueued-to-delivery N5 (1.547 ms) first. The own receipt’s seven cleanup operations take only 0.068 ms, and visible-progress-to-notification N2 0.051 ms. Calling all of this slow cleanup is inaccurate. N3 still has 5.584 ms unexplained by observed work: correlate notification publication, result-stripe pickup and decision entry; it is not proven pure scheduling.

Position 8.5 is 6.720 ms, combining ACK return, enqueue and handling—not pure RTT. Split reception→enqueue→dequeue for the same first-ACK identity. Position 12 now has an advantage, but State/durability algorithms were unchanged: this is not their isolated gain and does not justify weaker durability.

| Agent-free workload | H/J CPU ms/request | H/J average logical CPU equivalents | H heap KiB/request, before→after | H cumulative GC collection time ms, before→after |
|---|---:|---:|---:|---:|
| fixed-default | 0.695/0.393 | 1.914/1.940 | 19.490→19.151 | 136.000→146.000 |
| fixed-history | 0.407/0.260 | 1.888/1.932 | 19.240→19.231 | 39.000→41.000 |

Both engines approach the runner’s 2 logical CPUs, while H uses more CPU per request. Extra CPU work/competition merits investigation, but no hotspot or exclusive cause is established. Average logical CPU equivalents = Σprocess CPU time/Σresource-window time, not wall-clock queue time. Cumulative GC collection time is not STW pause time. These aggregates do not establish a GC-tail benefit.

fixed-default: Mean improved 2/3, P99 improved 3/3; fixed-history: Mean improved 3/3, P99 improved 2/3. Three shared-runner trials support this sample result only. The 2× target remains NOT_MET; do not translate diagnostic deltas into agent-free gains.

[Stages](pooled-stages.json) · [Paths](pipeline-paths.json) · [Delivery](pooled-delivery.json) · [Work](delivery-wait-detail.json) · [E2E/resources](pooled-fixed.json) · [Trials](stage-increments.json) · [Acceptance](acceptance.json)

<!-- OWNER_TURN_MEASURED_REVIEW_END -->

### Benefits and adoption limits

**fixed-default: This-run E2E improvement condition = PASS**. Requires lower Mean and no higher P99; this is separate from the 2× J target.

CPU 0.730→0.695 ms/request; heap allocation 19.490→19.151 KiB/request.

**fixed-history: This-run E2E improvement condition = PASS**. Requires lower Mean and no higher P99; this is separate from the 2× J target.

CPU 0.461→0.407 ms/request; heap allocation 19.240→19.231 KiB/request.

CI success cannot establish performance adoption. Both workloads must meet these E2E conditions to claim improvement in these samples; a lower local step, fewer allocations or fewer messages are insufficient. Three rotations are descriptive, not statistical significance or a guarantee across hardware.

## Overview: resource positions side by side

![Core resource-position latency](overview.en.svg)

The chart pools 3 × 2048 diagnostic requests per variant. Each position has its own mean/P99; never add percentiles. Positions 1–5 partition E2E, equivalently 1→9→12→3→4→5; 2 = 9 + 12; 9 includes 8 and overlaps 6/7. Position 12 counts only the request-wait portions of 10/11. When Apply precedes the durable marker, full 11 extends beyond 12; the late marker is separate, not additional request waiting. Original full 10/11 and parent 12 timings remain. Final fused storage commands may make 7 and 11 cover the same physical work: do not add them as total disk cost. J 10/11 are structural N/A, not zero. 🧵=handoff/queue, 💾=persistence, 🌐=transport/peer, 🧠=memory, 🧮=computation. JVM spikes require specific same-thread pause evidence; icons do not prove causality.

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 Admission / queue<br/>6.688 ms Mean / 42.006 ms P99"]
    H3["3. 🧮 Business computation<br/>0.085 ms Mean / 1.365 ms P99"]
    H4["4. 🧠 Install state<br/>0.068 ms Mean / 1.238 ms P99"]
    H5["5. 🧵 Return business result<br/>9.325 ms Mean / 85.693 ms P99"]
    H6["6. 🧵 Append storage queue<br/>3.383 ms Mean / 15.723 ms P99"]
    H7["7. 💾 Log persistence<br/>2.641 ms Mean / 9.092 ms P99"]
    H8["8. 🌐 Follower queue, disk and ACK<br/>14.203 ms Mean / 36.844 ms P99"]
    H9["9. 🧵 Send and durable quorum<br/>26.281 ms Mean / 72.913 ms P99"]
    H10["10. 🧵 Commit storage queue<br/>1.134 ms Mean / 5.805 ms P99"]
    H11["11. 💾 Commit persistence<br/>1.385 ms Mean / 5.430 ms P99<br/>Full 11; a late marker tail may extend beyond 12"]
    H12["12. 🧵 Commit dispatch to business start<br/>14.629 ms Mean / 61.387 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "includes" .-> H8
    H9 -. "overlaps" .-> H6 --> H7
    H12 -. "request-wait portion only" .-> H10 --> H11
    H7 -. "fused work may overlap; do not add" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 Admission / queue<br/>0.968 ms Mean / 6.961 ms P99"]
    J3["3. 🧮 Business computation<br/>0.106 ms Mean / 2.660 ms P99"]
    J4["4. 🧠 Install state<br/>0.077 ms Mean / 2.261 ms P99"]
    J5["5. 🧵 Return business result<br/>0.139 ms Mean / 3.657 ms P99"]
    J6["6. 🧵 Append storage queue<br/>1.002 ms Mean / 10.962 ms P99"]
    J7["7. 💾 Log persistence<br/>1.471 ms Mean / 9.790 ms P99"]
    J8["8. 🌐 Follower queue, disk and ACK<br/>10.869 ms Mean / 31.221 ms P99"]
    J9["9. 🧵 Send and durable quorum<br/>13.616 ms Mean / 39.168 ms P99"]
    J10["10. 🧵 Commit storage queue<br/>N/A"]
    J11["11. 💾 Commit persistence<br/>N/A"]
    J12["12. 🧵 Commit dispatch to business start<br/>16.281 ms Mean / 78.776 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "includes" .-> J8
    J9 -. "overlaps" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.en.mmd)

Diagnostic E2E (including observer cost):

| Variant | Mean/P99 ms |
|---|---:|
| H_BEFORE | 62.779 / 198.979 |
| H_AFTER | 57.076 / 183.799 |
| JRAFT | 31.187 / 112.252 |

Do not subtract diagnostic stages from agent-free E2E. The smallest leaf is the smallest observed operation, not a CPU-instruction atomic cost; wall time includes internal calls, waits, observers and pauses.

## Per-trial gains and regressions of the isolated fix

| Workload | Trial | Mean delta ms | P99 delta ms |
|---|---:|---:|---:|
| fixed-default | 1 | +1.401 | -2.912 |
| fixed-default | 2 | -0.670 | -9.157 |
| fixed-default | 3 | -2.879 | -1.561 |

Mean improved 2/3, regressed 1/3; P99 improved 3/3, regressed 0/3.

| Workload | Trial | Mean delta ms | P99 delta ms |
|---|---:|---:|---:|
| fixed-history | 1 | -1.340 | +2.404 |
| fixed-history | 2 | -0.128 | -0.203 |
| fixed-history | 3 | -3.994 | -5.153 |

Mean improved 3/3, regressed 0/3; P99 improved 2/3, regressed 1/3.

Negative means improvement; matching trial numbers are not simultaneous execution. The sole production variable is first-round accounting, with no larger window, batch, pool or turn budget. Do not credit earlier changes to this fix or subtract historical runners as causal evidence.

### Realized work: batches, forces and replication messages

| Workload | Variant | Leader append batches | Entries/batch | Three-node data forces | Metadata forces | Replication messages |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 1528.000 | 8.042 | 2569.000 | 2961.000 | 2128.000 |
| fixed-default | H_AFTER | 1342.000 | 9.156 | 2353.000 | 2738.000 | 2082.000 |
| fixed-default | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| fixed-history | H_BEFORE | 1318.000 | 9.323 | 2338.000 | 2702.000 | 2096.000 |
| fixed-history | H_AFTER | 1232.000 | 9.974 | 2252.000 | 2590.000 | 2088.000 |
| fixed-history | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |

Three-node snapshots are sequential and may exclude follower work completed after the snapshot. Amortized per-request work is not causal attribution. Replication messages include requests, ACKs and heartbeats, not packets; append batches are not fsync counts. Missing equivalent J counters remain UNKNOWN. Judge changed work alongside E2E, P99 and CPU.

[Physical counters](physical-counters.json)

## Source mechanisms: how both sides progress

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["🧵 Drain first batch and reserve indices"]
    H2["🧠 Count completed receipts/admission in continuation"]
    H3["🧵 Capacity/control barriers/4-round and time bounds remain"]
    H4["🌐💾 Turn-end send; per-peer W1; durable votes"]
    H5["💾 Local durability + quorum → persist commit progress"]
    H6["🧮🧵 Sequential Apply → active actual-result notification"]
    H1 --> H2 --> H3 --> H4 --> H5 --> H6
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["🧵 Apply consumer batches → log manager"]
    J2["🧠 Memory prefix for replication; separate disk consumer"]
    J3["🌐💾 Durable quorum → FSM notification"]
    J4["🧮 Sequential Apply → adapter completes Future"]
    J1 --> J2 --> J3 --> J4
  end
  H ~~~ J
```

[Mermaid](mechanism.en.mmd)

Untimed internal arrows have no invented durations; measurements are in resource figures and step tables. The fix enlarges no budget and retains commit, Apply, term and durability conditions.

## Details: all twelve positions

### 1. Submission / admission queue

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 7.670 / 45.344 | 6.688 / 42.006 | 0.968 / 6.961 | +5.719 ms / +590.61% | -0.982 ms / -12.80% |

**What the request waits for.** The caller submits into a bounded queue; the request then waits for the protocol owner to take its batch, validate it and reserve log indices.

**Source-confirmed mechanism.** H disk consumption already progresses independently, so admission need not await the preceding force. Requests still share one protocol owner with ACKs, storage receipts and control messages. Previously an idle entry admitted its first batch outside the inner loop, but the loop did not count that work. With no ACK/receipt it could exit despite queued requests and available capacity. Outer storage-receipt collection has the same omission. This change carries that completed work into one continuation decision without enlarging rounds or time budget. J separates admission, replicator and disk-consumer progress. J ends position 1 at log-manager entry, while H ends after index reservation; the entire gap cannot be assigned to this defect.

**Observed locations (Mean/P99).** Offer → batch drain: 6.078 / 38.341 → 5.156 / 34.465 ms. Drain → reservation: 0.943 / 6.977 → 0.928 / 8.405 ms.

These are parent partitions or explicitly repeated views. Changes in means do not establish an exclusive cross-engine cause without request-aligned evidence; quantiles do not add.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Use real-entry tests for idle-first, busy-entry, ACK progress and bounded exits; then check measured 1.3v2 residence. If it remains high, align the request with owner ACK/receipt/control work and execution gaps instead of labelling all time scheduling.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -3.338 ms / -7.36%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. Accepted to business Apply

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 44.847 / 145.450 | 40.910 / 119.984 | 29.897 / 105.375 | +11.014 ms / +36.84% | -3.937 ms / -8.78% |

**What the request waits for.** The log is admitted but business computation has not started; replication, durability and business-worker handoff remain.

**Source-confirmed mechanism.** This is the total admission-to-Apply wait, not separate work. Positions 9 and 12 partition it exactly.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Optimize the largest exclusive child in 9/12; moving a wait between positions is not removing it.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -25.466 ms / -17.51%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. Business computation

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 0.085 / 1.449 | 0.085 / 1.365 | 0.106 / 2.660 | -0.021 ms / -19.39% | -0.000 ms / -0.01% |

**What the request waits for.** The state-machine worker computes this account operation.

**Source-confirmed mechanism.** Both execute the same account algorithm. Wall time alone does not distinguish CPU, caches, JIT, allocation and pauses.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Locate complete-call CPU/allocation/JIT cost before changing business structures; ordinary writes still compute after commit.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -0.084 ms / -5.80%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. Immutable state installation

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 0.060 / 1.139 | 0.068 / 1.238 | 0.077 / 2.261 | -0.009 ms / -11.94% | +0.007 ms / +12.27% |

**What the request waits for.** Computation is complete; the state machine installs the result as new in-memory business state.

**Source-confirmed mechanism.** Both install the same business state. A tail in a short method does not establish extra business work; same-thread and allocation evidence are needed.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Change state structures only after identifying repeated copying/allocation; retain snapshot consistency and history semantics.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: +0.099 ms / +8.71%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. Applied result to observed completion

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 10.116 / 89.990 | 9.325 / 85.693 | 0.139 / 3.657 | +9.186 ms / +6608.57% | -0.791 ms / -7.82% |

**What the request waits for.** Apply has finished but the caller has not observed its result; notification, receipt retirement and delivery remain.

**Source-confirmed mechanism.** Both return actual results. H notifies a result stripe after Apply, retires receipts and dispatches; J completes its future from the FSM callback. H isolates callbacks with a handoff and no longer polls commit/Apply.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Use cold 5.1–5.6 to distinguish notification, worker wait, retirement and delivery. Optimize the largest exclusive part while preserving deadline, failure and term checks.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -4.297 ms / -4.78%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

### 6. Storage setup / queue

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 3.651 / 15.029 | 3.383 / 15.723 | 1.002 / 10.962 | +2.382 ms / +237.80% | -0.268 ms / -7.34% |

**What the request waits for.** The admitted log batch has not started persistence; task preparation and earlier queued storage work remain.

**Source-confirmed mechanism.** An index is assigned, but this append has not started storage. H still executes preceding log and commit tasks in per-replica order. Autonomous consumption does not make all queued I/O simultaneous. Continuing admission may move requests here sooner, lowering position 1 while increasing position 6. Only E2E improvement distinguishes removed waiting from relocation. J also has a disk queue but lacks H’s separate commit-index persistence task.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Correlate enqueue, preceding APPEND/COMMIT identities, actual start and force to test relocation from 1 to 6. Batch only adjacent compatible work, retaining term/snapshot/failure barriers; judge E2E and low-load tails together.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: +0.694 ms / +4.62%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader synchronous log persistence

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 3.196 / 8.666 | 2.641 / 9.092 | 1.471 / 9.790 | +1.170 ms / +79.49% | -0.555 ms / -17.36% |

**What the request waits for.** The storage worker writes this log batch and forces the information needed for recovery.

**Source-confirmed mechanism.** H forces log data before recovery metadata; J syncs a RocksDB WriteBatch. Zero-copy or transport changes cannot remove force. Compatible fusion shares eligible metadata publication without permitting pre-durability success.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Compare data/metadata force counts per batch and recovery gates; do not disable sync to improve numbers.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: +0.425 ms / +4.91%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. First send to first successful ACK

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 15.834 / 36.771 | 14.203 / 36.844 | 10.869 / 31.221 | +3.334 ms / +30.67% | -1.631 ms / -10.30% |

**What the request waits for.** After its first send, the leader waits for follower reception, durability, ACK return and ACK handling.

**Source-confirmed mechanism.** This includes send, follower reception/queueing/persistence, ACK return and leader handling; it is not pure network RTT. Both wait for durable votes. W1 is one in-flight slot per peer, released only after the previous ACK is processed. Turn-end batching already exists before this fix; no transport, zero-copy or window policy is added. Admission cadence may indirectly change realized sends. When first-ACK identity is missing, retain the complete parent population and mark missing children UNKNOWN rather than substitute all-follower averages.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Split the first-ACK path before changing follower queue/disk or ACK handling; retain UNKNOWN when identity is missing.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: +0.073 ms / +0.20%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. Accepted to commit dispatch

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 26.893 / 56.934 | 26.281 / 72.913 | 13.616 / 39.168 | +12.665 ms / +93.01% | -0.612 ms / -2.27% |

**What the request waits for.** An admitted request waits for first send, durable quorum and commit-task dispatch.

**Source-confirmed mechanism.** Separate 9A admission-to-first-send, 9B first-send-to-first-successful-ACK and 9C ACK-to-commit-dispatch. A first ACK need not satisfy quorum or local durability, so 9C is not pure dispatch overhead. The fix prevents completed outer admission from being treated as no progress; it does not guarantee another admitted batch, a larger send or bypass of W1. Both engines can replicate accepted memory logs. H still requires leader-local durability plus quorum; J can form a three-node majority from two durable followers. This experiment retains that difference.

**Observed locations (Mean/P99).** 9A: H_BEFORE 10.415 / 32.874 / H_AFTER 11.400 / 39.895 / JRAFT 2.667 / 9.725 ms. 9B = 8: H_BEFORE 15.834 / 36.771 / H_AFTER 14.203 / 36.844 / JRAFT 10.869 / 31.221 ms. 9C: H_BEFORE 0.643 / 4.982 / H_AFTER 0.678 / 6.429 / JRAFT 0.081 / 2.087 ms.

These are parent partitions or explicitly repeated views. Changes in means do not establish an exclusive cross-engine cause without request-aligned evidence; quantiles do not add.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** For 9A align accepted range, send eligibility, window release, preparation and actual send for the same batch. First verify earlier second-batch admission, then earlier transmission; a full 32-entry RPC cannot become 64. Trace 9B’s first ACK and identify 9C’s last unmet local-durability/vote/commit-capacity condition without removing safety checks.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: +15.979 ms / +28.07%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. Commit storage queue

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 1.251 / 6.021 | 1.134 / 5.805 | N/A | N/A | -0.117 ms / -9.33% |

**What the request waits for.** The H commit task is dispatched and waits to begin on storage; J has no equivalent independent task.

**Source-confirmed mechanism.** H persists commit progress after its prerequisite logs; J has no equivalent independent commit-index write in this path. H queue time reflects actual dependencies and consumer scheduling, not a missing J measurement.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Identify log tasks ahead of commit and test whether earlier admission increases this queue. Merge only adjacent compatible tasks, retain standalone idle flush and every failure completion.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -0.216 ms / -3.60%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

### 11. Commit metadata persistence

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 1.681 / 7.562 | 1.385 / 5.430 | N/A | N/A | -0.295 ms / -17.57% |

**What the request waits for.** H storage executes commit work to make committed progress recoverable after a crash; J has no independent equivalent.

**Source-confirmed mechanism.** H permits Apply after committed progress is recoverable; J has no equivalent standalone task. This also includes worker term/local-position checks. Term lookup uses an in-memory index, not an extra disk read, so 11 is not pure disk service. Compatible fusion may share metadata publication with a following APPEND; 11 remains that commit service span and may overlap 7.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Count fused versus standalone publications and verify data-before-metadata force and every completion on failure.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -2.132 ms / -28.19%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

### 12. Commit dispatch to business Apply

| Before Mean/P99 ms | After Mean/P99 ms | J Mean/P99 ms | After − J Mean | After − before Mean |
|---:|---:|---:|---:|---:|
| 17.955 / 109.247 | 14.629 / 61.387 | 16.281 / 78.776 | -1.651 ms / -10.14% | -3.325 ms / -18.52% |

**What the request waits for.** Commit is dispatched but business work has not started; H waits for commit durability and State handoff, while J waits for its FSM to reach the request.

**Source-confirmed mechanism.** H has dispatched commit but business execution has not begun: earlier storage work, commit persistence or preceding sequential State work may remain. J waits for FSM notification and preceding work without H’s independent commit-index write. Running State can observe forced durable progress before owner receipt collection, so the receipt is not every request’s prerequisite. Use the observed 12.1–12.4 order before assigning the remaining wait. State and durability algorithms are unchanged here; deltas may reflect upstream cadence.

**Observed locations (Mean/P99).** 12.1: 1.251 / 6.021 → 1.134 / 5.805 ms. 12.2: 1.681 / 7.562 → 1.385 / 5.430 ms. 12.3: 4.703 / 40.442 → 4.383 / 30.064 ms. 12.4: 10.319 / 87.392 → 7.726 / 41.721 ms.

These are parent partitions or explicitly repeated views. Changes in means do not establish an exclusive cross-engine cause without request-aligned evidence; quantiles do not add.

**Evidence boundary.** Timing deltas are measured; a source mechanism is not exclusive attribution. Non-execution, method wall time and aggregate GC cannot alone prove lock, CPU or JVM-pause causes.

**Next step.** Inspect 12.1–12.4 separately. Reducing owner pickup or State wait cannot expose unforced commit progress to Apply.

**Tried / ruled-out scope.** This run only repairs progress accounting for outer receipt collection/first admission and directly tests bounded continuation in 1/9. Changes in 6/12 can reflect admission, replication and storage cadence, not rewritten algorithms. Independent transport, storage and State changes are NOT RUN here; untested proposals are not ruled out.

After − before P99: -47.860 ms / -43.81%.

[Source / measurement owner](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## Children: identify specific waits

Admission schema 2 captures one timestamp after a batch drains, before emitting original per-request markers. Parent 1–12 and legacy 1.3/1.4 remain. New 1.1+1.2+1.3v2+1.4v2 and the legacy four spans each equal position 1; do not add the views. Observer lag is a boundary difference, not directly removable production time. Offer is marked at method entry and common drain after method return: 1.3v2 includes offer/drain work, observer cost and pauses, not pure queue residence. J lacks these H-specific markers: UNKNOWN.

### Position 1: corrected and legacy boundaries

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 Driver → runtime 🧵 | 0.569 / 9.387 | 0.522 / 6.613 | UNKNOWN |
| 1.2 Entry → offer marker 🧠 | 0.080 / 1.869 | 0.082 / 1.486 | UNKNOWN |
| 1.3v2 Offer → common batch drain 🧵 | 6.078 / 38.341 | 5.156 / 34.465 | UNKNOWN |
| 1.4v2 Common drain → reservation 🧠 | 0.943 / 6.977 | 0.928 / 8.405 | UNKNOWN |
| 1.3 legacy Offer → per-request drain (alternative view) | 6.339 / 39.359 | 5.415 / 35.134 | UNKNOWN |
| 1.4 legacy Per-request drain → reservation (alternative view) | 0.682 / 5.069 | 0.669 / 6.292 | UNKNOWN |
| Observer boundary lag: common drain → per-request marker (not additive) | 0.261 / 3.259 | 0.259 / 4.015 | UNKNOWN |

### Realized log batches: detect extra work from smaller batches

Count actual leader DURABLE batches covering all 6144 diagnostic entries per variant. Batch count is not fsync count and is separate from agent-free physical counters. J lacks the same batch marker: UNKNOWN.

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 676 | 9.089 |
| H_AFTER | 6144 | 703 | 8.740 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### Position 12: queue, durability, collection and State

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 Wait to execute commit 🧵 | 1.251 / 6.021 | 1.134 / 5.805 | UNKNOWN |
| 12.2 Execution/publication observation window 💾🧵 | 1.681 / 7.562 | 1.385 / 5.430 | UNKNOWN |
| 12.3 Callback boundary observed before Apply 🧵 | 4.703 / 40.442 | 4.383 / 30.064 | UNKNOWN |
| 12.4 Published progress → State computation 🧵 | 10.319 / 87.392 | 7.726 / 41.721 | UNKNOWN |

Schema 2 preserves three observed orders. Callback before Apply retains the original four parts. Durable marker ≤ Apply < callback assigns zero to 12.3 and marker-to-Apply to 12.4; the late callback is separate, not a prerequisite wait. Apply before the durable marker makes 12.2 an execution-start-to-Apply observation window with the actual force/publication split UNKNOWN. The marker follows durable publication: late observation does not imply premature Apply. Raw clocks, signed offsets and legacy intersections remain; full parent 10/11 service spans remain unchanged and parent 12 closes exactly.

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 827 / 6144 | 0 / 6144 |
| H_AFTER | 830 / 6144 | 1 / 6144 |
| JRAFT | N/A | N/A |

### Positions 8/9: before send, peer and acknowledgement

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A Admission → first send 🧵 | 10.415 / 32.874 | 11.400 / 39.895 | 2.667 / 9.725 |
| 9B First send → ACK (position 8) 🌐💾 | 15.834 / 36.771 | 14.203 / 36.844 | 10.869 / 31.221 |
| 9C ACK → commit dispatch 🧵 | 0.643 / 4.982 | 0.678 / 6.429 | 0.081 / 2.087 |
| 8.1 Send → follower entry 🌐 | 3.612 / 9.931 | 3.257 / 8.555 | UNKNOWN |
| 8.2 First-ACK follower queue 🧵 | 0.709 / 4.101 | 0.647 / 3.607 | UNKNOWN |
| 8.3 First-ACK follower persistence 💾 | 3.847 / 11.560 | 3.288 / 9.899 | UNKNOWN |
| 8.4 Follower durable → ACK 🧵 | 0.375 / 3.946 | 0.291 / 2.469 | UNKNOWN |
| 8.5 ACK return → leader handling 🌐🧵 | 7.291 / 26.399 | 6.720 / 23.102 | UNKNOWN |
| 8.3.1 First-ACK follower data force 💾 | 1.458 / 6.247 | 1.331 / 5.135 | UNKNOWN |
| 8.3.2 First-ACK follower metadata force 💾 | 0.779 / 4.024 | 0.702 / 3.526 | UNKNOWN |
| 8.3.3 First-ACK follower directory force 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 Remaining follower persistence work 🧵🧠 | 1.610 / 7.718 | 1.254 / 6.623 | UNKNOWN |
| All-follower queue (separate cohort) | 0.751 / 4.405 | 0.715 / 4.150 | 1.057 / 7.353 |
| All-follower persistence (separate cohort) | 3.998 / 11.736 | 3.461 / 10.554 | 1.935 / 6.291 |
| 12 Previous-business overlap | 2.827 / 25.411 | 2.354 / 13.836 | 6.214 / 29.579 |
| 12 Remaining wait | 15.127 / 84.958 | 12.276 / 53.739 | 10.067 / 61.867 |

9A+9B+9C equal 9 per request. 9C can still include local durability, not solely dispatch scheduling. All-follower samples cannot be added to the first-ACK path. If retries prevent attempt identity, affected full-cohort children remain UNKNOWN while parents/known subsets remain; slow requests are not dropped.

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A: what remains after the local durability marker

This partitions max(first send − local durability marker, 0), not all of 9A. Early sends contribute zero; all requests remain. Window blocking and owner work can coincide; declared priority makes an exclusive accounting view, not exclusive causation. Markers follow durability publication, so pre-marker sends do not directly prove pre-force sends.

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1559 / 6144 | 4.859 / 22.191 |
| H_AFTER | 941 / 6144 | 5.952 / 28.881 |
| JRAFT | 3093 / 6144 | 1.001 / 6.871 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.982 / 7.836 |
| H_BEFORE | pump other (`PUMP_OTHER`) | 0.438 / 3.526 |
| H_BEFORE | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.371 / 4.626 |
| H_BEFORE | commit check (`COMMIT_CHECK`) | 0.362 / 2.968 |
| H_BEFORE | inbox append (`INBOX_APPEND`) | 0.357 / 3.576 |
| H_BEFORE | owner other (`OWNER_OTHER`) | 0.181 / 2.549 |
| H_BEFORE | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.179 / 2.819 |
| H_BEFORE | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.176 / 2.450 |
| H_BEFORE | current preparation (`CURRENT_PREPARATION`) | 0.175 / 1.500 |
| H_BEFORE | current publication (`CURRENT_PUBLICATION`) | 0.163 / 2.111 |
| H_BEFORE | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.162 / 1.827 |
| H_BEFORE | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.152 / 2.597 |
| H_BEFORE | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.136 / 2.920 |
| H_BEFORE | previous outbound (`PREVIOUS_OUTBOUND`) | 0.126 / 3.443 |
| H_BEFORE | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.124 / 1.805 |
| H_BEFORE | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.107 / 1.895 |
| H_BEFORE | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.091 / 1.139 |
| H_BEFORE | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.084 / 2.952 |
| H_BEFORE | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.079 / 1.760 |
| H_BEFORE | window transition (`WINDOW_TRANSITION`) | 0.078 / 1.458 |
| H_BEFORE | inbox ack (`INBOX_ACK`) | 0.053 / 0.795 |
| H_BEFORE | other preparation (`OTHER_PREPARATION`) | 0.050 / 0.707 |
| H_BEFORE | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.048 / 1.081 |
| H_BEFORE | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.043 / 1.640 |
| H_BEFORE | inbox batch (`INBOX_BATCH`) | 0.041 / 1.905 |
| H_BEFORE | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.038 / 0.831 |
| H_BEFORE | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.022 / 0.651 |
| H_BEFORE | storage completion (`STORAGE_COMPLETION`) | 0.015 / 0.648 |
| H_BEFORE | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 / 0.071 |
| H_BEFORE | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.005 / 0.112 |
| H_BEFORE | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.088 |
| H_BEFORE | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.003 / 0.019 |
| H_BEFORE | heartbeat (`HEARTBEAT`) | 0.003 / 0.000 |
| H_BEFORE | other publication (`OTHER_PUBLICATION`) | 0.002 / 0.000 |
| H_BEFORE | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.020 |
| H_BEFORE | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_BEFORE | owner entry (`OWNER_ENTRY`) | 0.000 / 0.002 |
| H_AFTER | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.054 / 7.593 |
| H_AFTER | inbox append (`INBOX_APPEND`) | 0.642 / 8.180 |
| H_AFTER | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.517 / 5.103 |
| H_AFTER | pump other (`PUMP_OTHER`) | 0.493 / 3.930 |
| H_AFTER | commit check (`COMMIT_CHECK`) | 0.438 / 3.289 |
| H_AFTER | owner other (`OWNER_OTHER`) | 0.232 / 2.710 |
| H_AFTER | current preparation (`CURRENT_PREPARATION`) | 0.228 / 2.216 |
| H_AFTER | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.215 / 2.591 |
| H_AFTER | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.198 / 2.078 |
| H_AFTER | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.182 / 2.111 |
| H_AFTER | current publication (`CURRENT_PUBLICATION`) | 0.182 / 2.372 |
| H_AFTER | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.165 / 2.727 |
| H_AFTER | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.156 / 2.896 |
| H_AFTER | previous outbound (`PREVIOUS_OUTBOUND`) | 0.152 / 3.548 |
| H_AFTER | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.151 / 2.605 |
| H_AFTER | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.138 / 2.943 |
| H_AFTER | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.137 / 2.124 |
| H_AFTER | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.119 / 1.774 |
| H_AFTER | window transition (`WINDOW_TRANSITION`) | 0.087 / 1.671 |
| H_AFTER | inbox ack (`INBOX_ACK`) | 0.077 / 1.430 |
| H_AFTER | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.067 / 1.541 |
| H_AFTER | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.063 / 1.918 |
| H_AFTER | other preparation (`OTHER_PREPARATION`) | 0.062 / 1.475 |
| H_AFTER | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.049 / 1.032 |
| H_AFTER | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.046 / 1.756 |
| H_AFTER | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.038 / 0.697 |
| H_AFTER | inbox batch (`INBOX_BATCH`) | 0.020 / 0.445 |
| H_AFTER | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.014 / 0.048 |
| H_AFTER | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.010 / 0.104 |
| H_AFTER | storage completion (`STORAGE_COMPLETION`) | 0.010 / 0.446 |
| H_AFTER | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.005 / 0.032 |
| H_AFTER | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.122 |
| H_AFTER | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.002 / 0.024 |
| H_AFTER | other publication (`OTHER_PUBLICATION`) | 0.001 / 0.000 |
| H_AFTER | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_AFTER | owner entry (`OWNER_ENTRY`) | 0.000 / 0.002 |
| JRAFT | j before preparation (`J_BEFORE_PREPARATION`) | 0.768 / 6.012 |
| JRAFT | j send preparation (`J_SEND_PREPARATION`) | 0.234 / 2.898 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

### Position 5: retained notification and retirement detail

| Child | Before Mean/P99 ms | After Mean/P99 ms | J |
|---|---:|---:|---|
| 5.N1 State installation → visible index 🧠 | 0.289 / 4.454 | 0.262 / 4.151 | N/A |
| 5.N2 Visible index → notification 🧵 | 0.056 / 1.259 | 0.051 / 0.964 | N/A |
| 5.N3 Notification → response decision 🧵 | 7.621 / 79.560 | 7.063 / 72.440 | N/A |
| 5.N4 Decision → this receipt retired/enqueued 🧠 | 0.320 / 3.648 | 0.314 / 3.088 | N/A |
| 5.N5 Retired/enqueued → delivery 🧵 | 1.735 / 12.983 | 1.547 / 12.419 | N/A |
| 5.N6 Delivery → caller completion 🧵🧠 | 0.095 / 1.411 | 0.088 / 1.287 | N/A |

The six parts close to 5 per request; P99 does not add. 5.N2 includes progress publication/pauses, 5.N3 notification and handoff, 5.N5 preceding callbacks/other retirements. 5.N6 is local result decoding/Future completion through writeLocally, not a client network return. J lacks H-specific boundaries; N/A is not zero.

| Exclusive child | Before Mean/P99 ms | After Mean/P99 ms |
|---|---:|---:|
| Before notice: later complete Apply | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: prior notices | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: remainder including publication/probes/pauses | 0.056 / 1.259 | 0.051 / 0.964 |
| Notice to decision: other retirements | 0.510 / 5.577 | 0.714 / 5.413 |
| Notice to decision: prior callbacks | 0.824 / 11.349 | 0.765 / 7.851 |
| Notice to decision: unattributed remainder | 6.287 / 65.231 | 5.584 / 49.565 |
| Own receipt: seven retirement operations | 0.064 / 0.965 | 0.068 / 0.926 |
| Own decision/inter-operation remainder | 0.257 / 3.408 | 0.246 / 2.904 |
| Before delivery: other retirements | 0.140 / 1.887 | 0.151 / 1.696 |
| Before delivery: prior callbacks excluding retirement | 0.249 / 3.119 | 0.215 / 2.248 |
| Before delivery: unattributed remainder | 1.346 / 11.692 | 1.180 / 11.001 |

[Full barriers](delivery-barriers.json) · [Exclusive wait detail](delivery-wait-detail.json)

## Cold first writes and deeper children

Three fresh-JVM first writes per engine/probe profile. There is no previous business write, but startup includes election/NO_OP. With only three samples, P99/TPS are N/A and are not pooled with sustained load. Method self excludes observed children but includes unobserved calls, observer work and pauses; it is not CPU-instruction atomic cost.

Old/new internal classes are recorded only when present and invoked. Legacy PeerProtocolCodec.encode and new Encoding.writeTo are different implementation paths; a missing method is not zero time or evidence of acceleration. Compare common parent spans and agent-free E2E.

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 55.074 |
| probe-free | JRAFT | 1 | 15.304 |
| probe-free | JRAFT | 2 | 19.247 |
| probe-free | HYPERRAFT | 2 | 68.424 |
| probe-free | HYPERRAFT | 3 | 56.715 |
| probe-free | JRAFT | 3 | 18.533 |
| diagnostic | HYPERRAFT | 1 | 100.927 |
| diagnostic | JRAFT | 1 | 72.548 |
| diagnostic | JRAFT | 2 | 27.201 |
| diagnostic | HYPERRAFT | 2 | 119.942 |
| diagnostic | HYPERRAFT | 3 | 139.907 |
| diagnostic | JRAFT | 3 | 34.457 |

### HYPERRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 22.814 | 22.814 | `io.hyperraft.server.write.GroupWrites.accept` 17.579; `io.hyperraft.server.write.GroupWrites.receipt` 2.237; `UNOBSERVED` 1.318; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.713; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.312; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.304; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.141; `io.hyperraft.server.write.WriteResultStripe.accept` 0.054; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.052; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.030; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.022; `io.hyperraft.server.write.PendingWrites.admit` 0.021; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 Runtime entry → offer call | 22.814 → 23.244 | 0.430 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.401; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.030 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 23.244 → 24.116 | 0.872 | `UNOBSERVED` 0.872 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 24.116 → 25.663 | 1.546 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.664; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.499; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.225; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.079; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.048; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.012 |
| 3.1 🧮🧠 Business computation begin → end | 82.137 → 82.207 | 0.070 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.053; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.008; `io.hyperraft.benchmark.account.AccountComputation.result` 0.006; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.003 |
| 4.1 🧠 Computation done → state installed | 82.207 → 91.234 | 9.027 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 4.674; `io.hyperraft.benchmark.account.ReceiptHistory.add` 4.322; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 91.234 → 95.942 | 4.707 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.684; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.331; `UNOBSERVED` 0.248; `io.hyperraft.runtime.state.WriteApplication.applied` 0.194; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.127; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.095; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.005 |
| 5.2 🧵🧠 Apply marker → result publication | 95.942 → 95.988 | 0.046 | `UNOBSERVED` 0.046 |
| 5.3 🧵 Result published → result worker consumes | 95.988 → 96.123 | 0.135 | `UNOBSERVED` 0.135 |
| 5.4 🧵🧠 Result consumed → response decision | 96.123 → 96.201 | 0.077 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.066; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.004; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 96.201 → 97.296 | 1.095 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.465; `io.hyperraft.server.write.WriteReceipt.outcome` 0.201; `io.hyperraft.server.write.PendingWrites.finish` 0.180; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.098; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.027; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.026; `io.hyperraft.server.write.WriteDeadlines.remove` 0.020; `io.hyperraft.runtime.state.WriteApplication.close` 0.019; `io.hyperraft.server.write.PendingWrites.drain` 0.016; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 97.296 → 100.927 | 3.631 | `io.hyperraft.benchmark.account.AccountCodec.readResult` 2.651; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.400; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.208; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.187; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.060; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.059; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.023; `io.hyperraft.observability.metric.ClientObservation.completed` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 25.663 → 62.479 | 36.816 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 22.533; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.953; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.188; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 1.955; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.144; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.935; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.872; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.705; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.342; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.325; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.297; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.157; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.111; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.052; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.038; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.030; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.028; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.026; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.017; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 62.479 → 65.213 | 2.734 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.128; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.309; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.089; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.067; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.031; `io.hyperraft.storage.log.FileLogStorage.append` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 25.663 → 57.975 | 32.312 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 22.533; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.953; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.167; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.681; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.410; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.342; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.325; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.297; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.157; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.115; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.111; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.038; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.030; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.026; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.016; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 57.975 → 68.926 | 10.950 | `UNOBSERVED` 10.950 |
| 9.3 🧵💾 First ACK → commit dispatch | 68.926 → 69.528 | 0.603 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.578; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.014; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 57.975 → 59.042 | 1.067 | `UNOBSERVED` 1.067 |
| 8.2 🧵 Follower handling → storage start | 59.042 → 59.598 | 0.557 | `UNOBSERVED` 0.557 |
| 8.3 💾🧵 Follower storage start → durable marker | 59.598 → 61.733 | 2.135 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.504; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.231; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.102; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.082; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.037; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.020; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 61.733 → 62.719 | 0.986 | `UNOBSERVED` 0.986 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 62.719 → 68.926 | 6.207 | `UNOBSERVED` 6.207 |
| 10.1 🧵 Commit dispatch → execution start | 69.528 → 70.210 | 0.681 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.294; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.271; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.029; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 70.210 → 72.588 | 2.379 | `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 1.441; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.720; `io.hyperraft.storage.log.FileLogStorage.publish` 0.089; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.049; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 72.588 → 72.857 | 0.268 | `UNOBSERVED` 0.219; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 72.857 → 82.137 | 9.281 | `io.hyperraft.benchmark.account.AccountCodec.decode` 6.505; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 1.874; `UNOBSERVED` 0.863; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 59.598 → 61.733 | 2.135 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.504; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.231; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.102; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.082; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.037; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.020; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 63.816 → 65.504 | 1.688 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.304; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.091; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.062; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.059; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.050; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -9.281 ms, durable marker − Apply = -9.549 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 1.579 |
| driverToRuntime | 22.814 |
| offerToBatchDrain | 0.839 |
| serverToOffer | 0.430 |
| Observer marker lag (not additive) | 0.032 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 22.205 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.608 |
| 5.5 | `UNOBSERVED` | 0.361 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.080 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.140 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.003 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.024 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.473 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.006 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.010 |
| 5.6 | `UNOBSERVED` | 3.631 |

### JRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 5.605 | 5.605 | `io.hyperraft.benchmark.account.AccountCodec.encode` 1.983; `UNOBSERVED` 1.506; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.030; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.593; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.243; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.119; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.105; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.018; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.009 |
| 1.2 🧵 After apply call → log-manager admission | 5.605 → 6.293 | 0.688 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.510; `UNOBSERVED` 0.178 |
| 3.1 🧮🧠 Business computation begin → end | 45.463 → 51.041 | 5.579 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 5.501; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.031; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.028; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 Computation done → state installed | 51.041 → 61.631 | 10.590 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 5.156; `io.hyperraft.benchmark.account.ReceiptHistory.add` 3.918; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.441; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.023; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.022; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.012 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 61.631 → 72.548 | 10.917 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 9.312; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.476; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.273; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.273; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.231; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.128; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.064; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.037; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.019; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.016 |
| 6.1 🧵 Admission → append storage start | 6.293 → 15.965 | 9.671 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 8.421; `UNOBSERVED` 0.696; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.538; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.008 |
| 7.1 💾🧵 Append start → durable marker | 15.965 → 17.325 | 1.360 | `org.rocksdb.RocksDB.write` 1.115; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.077; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.070; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.035; `UNOBSERVED` 0.013 |
| 9.1 🧵🧠 Admission → first send | 6.293 → 20.273 | 13.979 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 8.421; `UNOBSERVED` 5.004; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.538; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.008 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 20.273 → 33.178 | 12.906 | `UNOBSERVED` 12.906 |
| 9.3 🧵💾 First ACK → commit dispatch | 33.178 → 33.234 | 0.056 | `UNOBSERVED` 0.056 |
| 8.1 🌐💾 First send → first ACK (full 8) | 20.273 → 33.178 | 12.906 | `UNOBSERVED` 12.906 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 33.234 → 45.463 | 12.228 | `io.hyperraft.benchmark.account.AccountCodec.decode` 5.720; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 4.744; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 1.020; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.622; `UNOBSERVED` 0.113; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.009 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 31.083 → 32.394 | 1.311 | `org.rocksdb.RocksDB.write` 0.757; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.447; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.055; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.024; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.010 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 30.224 → 30.723 | 0.499 | `org.rocksdb.RocksDB.write` 0.364; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.044; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.042; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.022; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.009 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 5.605 |

### JRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 4.066 | 4.066 | `io.hyperraft.benchmark.JraftAccountReplica.append` 1.112; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.986; `UNOBSERVED` 0.933; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.705; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.115; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.112; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.069; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.021; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.013 |
| 1.2 🧵 After apply call → log-manager admission | 4.066 → 4.066 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 22.962 → 23.715 | 0.753 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.681; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.027; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.025; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 Computation done → state installed | 23.715 → 25.266 | 1.551 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.613; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.467; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.391; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.024; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.023; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.015 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 25.266 → 27.201 | 1.935 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.550; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.373; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.266; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.241; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.236; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.117; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.026; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.024; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.022; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.016 |
| 6.1 🧵 Admission → append storage start | 4.066 → 10.436 | 6.370 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.687; `UNOBSERVED` 1.517; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.143; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.014; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.009 |
| 7.1 💾🧵 Append start → durable marker | 10.436 → 11.472 | 1.036 | `org.rocksdb.RocksDB.write` 0.821; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.081; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.047; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.022; `UNOBSERVED` 0.014 |
| 9.1 🧵🧠 Admission → first send | 4.066 → 10.692 | 6.626 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.687; `UNOBSERVED` 1.772; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.143; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.014; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.009 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 10.692 → 21.048 | 10.357 | `UNOBSERVED` 10.357 |
| 9.3 🧵💾 First ACK → commit dispatch | 21.048 → 21.100 | 0.052 | `UNOBSERVED` 0.052 |
| 8.1 🌐💾 First send → first ACK (full 8) | 10.692 → 21.048 | 10.357 | `UNOBSERVED` 10.357 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 21.100 → 22.962 | 1.862 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.810; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.791; `UNOBSERVED` 0.191; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.043; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 17.504 → 19.941 | 2.437 | `org.rocksdb.RocksDB.write` 2.139; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.119; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.090; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.067; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.015; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 17.744 → 18.780 | 1.035 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.547; `org.rocksdb.RocksDB.write` 0.405; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.012; `UNOBSERVED` 0.007 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.066 |

### HYPERRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 42.595 | 42.595 | `io.hyperraft.server.write.GroupWrites.accept` 24.074; `io.hyperraft.server.write.GroupWrites.receipt` 12.690; `io.hyperraft.benchmark.account.AccountCodec.encode` 2.317; `UNOBSERVED` 2.026; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.539; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.431; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.229; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.086; `io.hyperraft.server.write.PendingWrites.admit` 0.074; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.038; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.036; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.023; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 Runtime entry → offer call | 42.595 → 44.810 | 2.216 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 2.180; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.036 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 44.810 → 48.877 | 4.067 | `UNOBSERVED` 4.067 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 48.877 → 52.217 | 3.341 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.940; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.879; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.393; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.079; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.012 |
| 3.1 🧮🧠 Business computation begin → end | 101.001 → 106.800 | 5.799 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 5.730; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.030; `io.hyperraft.benchmark.account.AccountComputation.result` 0.029; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.010 |
| 4.1 🧠 Computation done → state installed | 106.800 → 108.670 | 1.870 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.355; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.465; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.022; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 108.670 → 110.379 | 1.710 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.380; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.177; `io.hyperraft.runtime.state.WriteApplication.applied` 0.043; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.033; `UNOBSERVED` 0.032; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 110.379 → 110.418 | 0.038 | `UNOBSERVED` 0.038 |
| 5.3 🧵 Result published → result worker consumes | 110.418 → 111.012 | 0.594 | `UNOBSERVED` 0.594 |
| 5.4 🧵🧠 Result consumed → response decision | 111.012 → 111.666 | 0.655 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.644; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 111.666 → 114.778 | 3.111 | `io.hyperraft.server.write.WriteReceipt.delivery` 1.037; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.964; `io.hyperraft.server.write.PendingWrites.finish` 0.439; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.202; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.198; `io.hyperraft.server.write.WriteReceipt.outcome` 0.161; `io.hyperraft.server.write.WriteDeadlines.remove` 0.021; `io.hyperraft.runtime.state.WriteApplication.close` 0.016; `io.hyperraft.server.write.PendingWrites.drain` 0.016; `io.hyperraft.server.write.WriteReceipt.close` 0.013; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.009; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.007; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 114.778 → 119.942 | 5.164 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 2.564; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.956; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.797; `io.hyperraft.observability.metric.ClientObservation.completed` 0.314; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.259; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.171; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.055; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.015; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 52.217 → 88.797 | 36.580 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.650; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.598; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 3.856; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 2.040; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.975; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.410; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.378; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.297; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.196; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.182; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.178; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.148; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.144; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.131; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.038; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.036; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.032; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.029; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.028; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.022; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.022; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003 |
| 7.1 💾🧵 Append start → durable marker | 88.797 → 91.762 | 2.964 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.092; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.469; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.110; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.079; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.069; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.044; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.append` 0.025; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 Admission → first send | 52.217 → 85.003 | 32.785 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.650; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.598; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 3.809; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.382; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.500; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.378; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.292; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.182; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.169; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.160; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.144; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.143; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.038; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.036; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.028; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.022; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.022; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 85.003 → 93.597 | 8.594 | `UNOBSERVED` 8.594 |
| 9.3 🧵💾 First ACK → commit dispatch | 93.597 → 93.684 | 0.087 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.056; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.018; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 85.003 → 87.871 | 2.868 | `UNOBSERVED` 2.868 |
| 8.2 🧵 Follower handling → storage start | 87.871 → 88.260 | 0.389 | `UNOBSERVED` 0.389 |
| 8.3 💾🧵 Follower storage start → durable marker | 88.260 → 90.090 | 1.831 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.363; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.105; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.049; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 90.090 → 90.295 | 0.205 | `UNOBSERVED` 0.205 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 90.295 → 93.597 | 3.302 | `UNOBSERVED` 3.302 |
| 10.1 🧵 Commit dispatch → execution start | 93.684 → 93.873 | 0.190 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.095; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.027; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.025; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.011; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 93.873 → 94.783 | 0.910 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.518; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.270; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.066; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 94.783 → 95.828 | 1.045 | `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.284; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.262; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.147; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.105; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.084; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.065; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.022; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.014; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.007; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 95.828 → 101.001 | 5.173 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.767; `UNOBSERVED` 1.846; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.325; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.215; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.019 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 87.922 → 90.873 | 2.951 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.930; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.551; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.127; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.086; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.042; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.040; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 88.260 → 90.090 | 1.831 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.363; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.105; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.049; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -5.173 ms, durable marker − Apply = -6.218 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 3.400 |
| driverToRuntime | 42.595 |
| offerToBatchDrain | 4.007 |
| serverToOffer | 2.216 |
| Observer marker lag (not additive) | 0.059 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 40.153 |
| 1.1 | `WRITE_RESULT_RESERVE` | 2.441 |
| 5.5 | `UNOBSERVED` | 0.800 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.982 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.242 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.025 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 1.048 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.006 |
| 5.6 | `UNOBSERVED` | 5.164 |

### HYPERRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 68.788 | 68.788 | `io.hyperraft.server.write.GroupWrites.accept` 49.900; `io.hyperraft.server.write.GroupWrites.receipt` 9.963; `UNOBSERVED` 5.291; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.583; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.777; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.547; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.372; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.214; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.037; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.027; `io.hyperraft.server.write.PendingWrites.admit` 0.025; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.022; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 Runtime entry → offer call | 68.788 → 69.530 | 0.742 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.714; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.029 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 69.530 → 75.096 | 5.566 | `UNOBSERVED` 5.566 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 75.096 → 79.525 | 4.429 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 3.755; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.423; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.150; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.039; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.028; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.014 |
| 3.1 🧮🧠 Business computation begin → end | 125.228 → 131.979 | 6.751 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 6.734; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.010; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 4.1 🧠 Computation done → state installed | 131.979 → 132.734 | 0.754 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.182; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.178; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.172; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.128; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.078; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 132.734 → 137.091 | 4.358 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 2.240; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.984; `io.hyperraft.runtime.state.WriteApplication.applied` 0.038; `UNOBSERVED` 0.037; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.011; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply marker → result publication | 137.091 → 137.138 | 0.046 | `UNOBSERVED` 0.046 |
| 5.3 🧵 Result published → result worker consumes | 137.138 → 137.343 | 0.205 | `UNOBSERVED` 0.205 |
| 5.4 🧵🧠 Result consumed → response decision | 137.343 → 137.414 | 0.071 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.061; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 137.414 → 138.117 | 0.703 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.254; `io.hyperraft.server.write.PendingWrites.finish` 0.161; `io.hyperraft.server.write.WriteReceipt.outcome` 0.134; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.028; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.024; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.014; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.012; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.009; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 138.117 → 139.907 | 1.790 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.273; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.174; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.167; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.047; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.039; `io.hyperraft.observability.metric.ClientObservation.completed` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 79.525 → 107.793 | 28.268 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.792; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 4.251; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 2.306; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.283; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.330; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 1.091; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.542; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.460; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.382; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.315; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.113; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.072; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.053; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.039; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.032; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.032; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.012; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 107.793 → 114.167 | 6.374 | `io.hyperraft.storage.file.DurableFileIo$1.force` 5.742; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.291; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.115; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.038; `io.hyperraft.storage.log.FileLogStorage.append` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 79.525 → 105.404 | 25.878 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.792; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 4.251; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 2.306; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.261; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.330; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.289; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.191; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.113; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.053; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.046; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.039; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.032; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 105.404 → 117.211 | 11.807 | `UNOBSERVED` 11.807 |
| 9.3 🧵💾 First ACK → commit dispatch | 117.211 → 117.309 | 0.098 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.059; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.029; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 105.404 → 107.149 | 1.745 | `UNOBSERVED` 1.745 |
| 8.2 🧵 Follower handling → storage start | 107.149 → 107.792 | 0.643 | `UNOBSERVED` 0.643 |
| 8.3 💾🧵 Follower storage start → durable marker | 107.792 → 114.032 | 6.239 | `io.hyperraft.storage.file.DurableFileIo$1.force` 4.527; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 1.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.354; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.083; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.048; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 114.032 → 114.182 | 0.151 | `UNOBSERVED` 0.151 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 114.182 → 117.211 | 3.028 | `UNOBSERVED` 3.028 |
| 10.1 🧵 Commit dispatch → execution start | 117.309 → 117.909 | 0.600 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.216; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.150; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.058; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.023; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.015; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.012; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `UNOBSERVED` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.007; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.005; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.004; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 117.909 → 119.097 | 1.188 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.036; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.052; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.051; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.009; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 119.097 → 119.236 | 0.139 | `UNOBSERVED` 0.082; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 119.236 → 125.228 | 5.993 | `io.hyperraft.benchmark.account.AccountCodec.decode` 5.350; `UNOBSERVED` 0.616; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.011; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.011; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 107.792 → 114.032 | 6.239 | `io.hyperraft.storage.file.DurableFileIo$1.force` 4.527; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 1.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.354; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.083; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.048; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 109.603 → 114.032 | 4.429 | `io.hyperraft.storage.file.DurableFileIo$1.write` 3.466; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.708; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.052; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.052; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.029; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -5.993 ms, durable marker − Apply = -6.131 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 4.487 |
| driverToRuntime | 68.788 |
| offerToBatchDrain | 5.508 |
| serverToOffer | 0.742 |
| Observer marker lag (not additive) | 0.058 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 66.230 |
| 1.1 | `WRITE_RESULT_RESERVE` | 2.558 |
| 5.5 | `UNOBSERVED` | 0.289 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.037 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.064 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.023 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.279 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 1.790 |

### JRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 4.535 | 4.535 | `UNOBSERVED` 1.546; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.197; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.888; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.580; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.113; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.107; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.070; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.013 |
| 1.2 🧵 After apply call → log-manager admission | 4.535 → 4.535 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 26.978 → 27.624 | 0.646 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.588; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.024; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.020; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 🧠 Computation done → state installed | 27.624 → 30.372 | 2.749 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.557; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.583; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.504; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.044; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.026; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 30.372 → 34.457 | 4.084 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` 2.155; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.558; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.430; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.258; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.231; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.216; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.105; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.027; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.027; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.012 |
| 6.1 🧵 Admission → append storage start | 4.535 → 8.533 | 3.998 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.772; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.192; `UNOBSERVED` 0.019; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 Append start → durable marker | 8.533 → 11.141 | 2.608 | `org.rocksdb.RocksDB.write` 1.455; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.945; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.106; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.052; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.037; `UNOBSERVED` 0.013 |
| 9.1 🧵🧠 Admission → first send | 4.535 → 11.630 | 7.096 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.772; `UNOBSERVED` 3.116; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.192; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 11.630 → 23.052 | 11.422 | `UNOBSERVED` 11.422 |
| 9.3 🧵💾 First ACK → commit dispatch | 23.052 → 23.108 | 0.056 | `UNOBSERVED` 0.056 |
| 8.1 🌐💾 First send → first ACK (full 8) | 11.630 → 23.052 | 11.422 | `UNOBSERVED` 11.422 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 23.108 → 26.978 | 3.869 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.978; `io.hyperraft.benchmark.account.AccountCodec.decode` 1.385; `UNOBSERVED` 0.448; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.038; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 21.417 → 21.907 | 0.490 | `org.rocksdb.RocksDB.write` 0.301; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.060; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.029; `UNOBSERVED` 0.014 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 20.142 → 22.303 | 2.162 | `org.rocksdb.RocksDB.write` 1.968; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.085; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.032; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.029; `UNOBSERVED` 0.011 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.535 |

Complete calls, CPU values and JVM overlaps remain in single-summary.json. Temporal JVM overlap is correlation, not additive time or automatic causation.

## Limits and systemic next steps

Positions 1, 6, 9 and 12 are not four unrelated slow functions. Earlier admission changes storage queues and send batches; commit depends on durable votes, and State on recoverable commit progress. First isolate the real-entry progress defect, then correlate preceding storage tasks, send windows and commit/State conditions along the same request. Rewriting every component together would lose attribution. Zero-copy/direct buffers remove only some copying/allocation, not these dependencies. This run neither proves the design cannot beat J nor guarantees half its latency. Beating J and halving its latency are distinct thresholds. Dedicated, multi-host, long-capacity and additional low-load fairness timing are NOT RUN.

[Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)
