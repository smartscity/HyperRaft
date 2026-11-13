# Two result-delivery changes: overview and step comparison

D is the unchanged baseline with identical probes; A publishes each applied entry; B adds chunked retirement/delivery. 36 sustained and 12 cold cases against JRaft 1.4.1, W1, batch32 and synchronous durability. Three replicas share one JVM on a hosted runner. CPU/heap allocation are process totals, not production capacity or zero-GC proof.

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43429919913) · [Evidence](evidence.md) · [Publication audit / 最终验收](publication.md)

## Overview: agent-free E2E and resources

| Workload | Variant | Mean / P99 / P99.9 ms | TPS | CPU ms/request | Heap KiB/request |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 21.350 / 190.038 / 341.497 | 2894.6 | 0.555 | 19.243 |
| fixed-default | H_S1 | 19.614 / 99.506 / 141.333 | 3148.8 | 0.597 | 22.698 |
| fixed-default | H_AFTER | 26.331 / 232.740 / 321.600 | 2376.4 | 0.688 | 22.810 |
| fixed-default | JRAFT | 9.457 / 38.107 / 48.415 | 6351.1 | 0.302 | 15.731 |
| fixed-history | H_BEFORE | 10.771 / 96.105 / 187.702 | 5718.3 | 0.306 | 19.005 |
| fixed-history | H_S1 | 15.009 / 226.920 / 246.308 | 4162.7 | 0.398 | 22.117 |
| fixed-history | H_AFTER | 15.996 / 188.858 / 294.617 | 3886.6 | 0.420 | 22.392 |
| fixed-history | JRAFT | 11.098 / 130.357 / 291.933 | 5612.6 | 0.236 | 15.307 |

**Verdict: both changes and validation are complete, but performance adoption is not accepted.** B regresses default E2E and CPU versus D and remains slower than JRaft; the position-5 analysis explains gains, losses and next steps.

Measured 2026-11-13. Current production code matches B; common Benchmark source `044d6ce9412a59d603031fadb1d6715c646f6bd3`。Post-measurement changes add offline analysis, report and evidence only; this is not another timed run.

Fixed work has no Java agent/stage probes, but benchmark.observe production counters remain enabled. The 512 warmup writes use another fleet in the same JVM; the timed fleet is rebuilt. History preloads 4096 writes before counter baselines. Heap excludes direct/native/mmap. Three rotated trials have position sums of 7 or 8, not perfect balance; requests are not independent significance samples. Production RPC correctness is tested, but network-client RPC performance is outside this embedded benchmark.


Cumulative increments are not isolated ablations. Per-trial directions and Mean/P99/CPU/allocation values are in [increments](stage-increments.json). Never add percentiles or overlapping spans.

## Overview: resource positions side by side

![Core resource-position latency](overview.en.svg)

The chart pools 3 × 2048 diagnostic requests per variant. Each position has its own mean/P99; never add percentiles. Positions 1–5 partition E2E, equivalently 1→9→12→3→4→5; 2 = 9 + 12; 9 includes 8 and overlaps 6/7. Position 12 counts only the request-wait portions of 10/11. When Apply precedes the durable marker, full 11 extends beyond 12; the late marker is separate, not additional request waiting. Original full 10/11 and parent 12 timings remain. Final fused storage commands may make 7 and 11 cover the same physical work: do not add them as total disk cost. J 10/11 are structural N/A, not zero. 🧵=handoff/queue, 💾=persistence, 🌐=transport/peer, 🧠=memory, 🧮=computation. JVM spikes require specific same-thread pause evidence; icons do not prove causality.

![Flow](flow.en.svg)

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 Admission / queue<br/>4.621 ms Mean / 34.245 ms P99"]
    H3["3. 🧮 Business computation<br/>0.069 ms Mean / 1.031 ms P99"]
    H4["4. 🧠 Install state<br/>0.042 ms Mean / 0.781 ms P99"]
    H5["5. 🧵 Return business result<br/>3.586 ms Mean / 35.501 ms P99"]
    H6["6. 🧵 Append storage queue<br/>10.036 ms Mean / 160.041 ms P99"]
    H7["7. 💾 Log persistence<br/>4.973 ms Mean / 135.780 ms P99"]
    H8["8. 🌐 Follower queue, disk and ACK<br/>16.907 ms Mean / 156.803 ms P99"]
    H9["9. 🧵 Send and durable quorum<br/>35.826 ms Mean / 198.058 ms P99"]
    H10["10. 🧵 Commit storage queue<br/>3.033 ms Mean / 57.420 ms P99"]
    H11["11. 💾 Commit persistence<br/>3.380 ms Mean / 131.593 ms P99<br/>Full 11; a late marker tail may extend beyond 12"]
    H12["12. 🧵 Commit dispatch to business start<br/>23.892 ms Mean / 168.787 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "includes" .-> H8
    H9 -. "overlaps" .-> H6 --> H7
    H12 -. "request-wait portion only" .-> H10 --> H11
    H7 -. "fused work may overlap; do not add" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 Admission / queue<br/>0.801 ms Mean / 8.451 ms P99"]
    J3["3. 🧮 Business computation<br/>0.050 ms Mean / 1.326 ms P99"]
    J4["4. 🧠 Install state<br/>0.040 ms Mean / 1.173 ms P99"]
    J5["5. 🧵 Return business result<br/>0.067 ms Mean / 1.641 ms P99"]
    J6["6. 🧵 Append storage queue<br/>1.995 ms Mean / 32.540 ms P99"]
    J7["7. 💾 Log persistence<br/>2.008 ms Mean / 27.850 ms P99"]
    J8["8. 🌐 Follower queue, disk and ACK<br/>10.341 ms Mean / 79.451 ms P99"]
    J9["9. 🧵 Send and durable quorum<br/>13.754 ms Mean / 96.884 ms P99"]
    J10["10. 🧵 Commit storage queue<br/>N/A"]
    J11["11. 💾 Commit persistence<br/>N/A"]
    J12["12. 🧵 Commit dispatch to business start<br/>6.713 ms Mean / 36.942 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "includes" .-> J8
    J9 -. "overlaps" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.en.mmd)

![Stage 5](barriers.en.svg)

## Position 5: exclusive child intervals

| Span | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J |
|---|---:|---:|---:|---|
| 5.N1 🧠 Installed → visible applied index | 0.090 / 1.198 | 0.165 / 2.481 | 0.183 / 2.677 | N/A |
| 5.N2 🧵 Visible → notification (batch tail/progress publication) | 5.184 / 52.072 | 0.282 / 2.737 | 0.288 / 2.767 | N/A |
| 5.N3 🧵 Notification → response decision | 3.371 / 28.651 | 1.169 / 6.016 | 2.358 / 29.983 | N/A |
| 5.N4 🧠 Decision → this receipt retired/enqueued | 0.133 / 1.427 | 0.144 / 1.539 | 0.168 / 2.078 | N/A |
| 5.N5 🧵 Retired/enqueued → actual delivery | 4.952 / 28.816 | 0.941 / 10.693 | 0.535 / 6.650 | N/A |
| 5.N6 🧵 Delivery → caller completion | 0.034 / 0.663 | 0.060 / 1.048 | 0.054 / 0.906 | N/A |

5.N1–5.N6 are a new exclusive view; legacy 5.1–5.6 details remain and must not be added to it. All six children close exactly to position 5 per request. Notification-to-decision starts at notification invocation, including that call and worker handoff; it is not pure queue waiting. Retired-to-delivery includes other retirement, preceding callbacks and pauses, not pure cleanup CPU. J has no equivalent H barriers; compare its full 5 and E2E, never invented zeros.

### Observed work inside waiting windows (overlays, not extra time)

| Overlay | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |
|---|---:|---:|---:|
| Later business before notification | 1.102 / 14.611 | 0.000 / 0.000 | 0.000 / 0.000 |
| Other receipt retirement before delivery | 0.477 / 3.987 | 0.063 / 1.148 | 0.033 / 0.662 |
| Preceding callbacks before delivery | 0.780 / 5.045 | 0.184 / 2.742 | 0.074 / 1.361 |

### Exclusive work partitions within each barrier

| Parent / child | D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms |
|---|---:|---:|---:|
| Before notice: later complete Apply (including result encoding) | 2.039 / 26.416 | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: earlier notification calls (wall time) | 0.410 / 3.921 | 0.000 / 0.000 | 0.000 / 0.000 |
| Before notice: remainder (progress publication, probes, pauses) | 2.735 / 24.070 | 0.282 / 2.737 | 0.288 / 2.767 |
| Notice to decision: other cleanup on this worker | 0.452 / 4.729 | 0.047 / 0.628 | 0.101 / 1.477 |
| Notice to decision: earlier callbacks on this worker | 0.061 / 1.469 | 0.053 / 1.210 | 0.205 / 4.445 |
| Notice to decision: unattributed remainder | 2.858 / 26.649 | 1.069 / 5.490 | 2.052 / 25.478 |
| Own cleanup: seven measured operations | 0.027 / 0.453 | 0.025 / 0.426 | 0.031 / 0.517 |
| Own cleanup: decision and inter-operation remainder | 0.105 / 1.280 | 0.120 / 1.470 | 0.136 / 1.823 |
| Before delivery: other receipt retirement | 0.477 / 3.987 | 0.063 / 1.148 | 0.033 / 0.662 |
| Before delivery: preceding callbacks, excluding nested retirement | 0.780 / 5.045 | 0.184 / 2.742 | 0.074 / 1.361 |
| Before delivery: remaining time outside those operations | 3.695 / 24.084 | 0.694 / 8.217 | 0.428 / 6.076 |

The first three rows partition visible-to-notification; the next three partition notification-to-decision; the next two partition decision-to-retired; the final three partition retired-to-delivery. Each request closes in nanoseconds; P99 values do not add. Remainder is unattributed, not inferred idleness or OS scheduling. APPLY_EXECUTE is wall time including possible pauses, not pure business CPU.

### Verdict: shorter barriers, but the whole path did not improve

Correctness gates and Benchmark qualification PASS; performance adoption is **NOT ACCEPTED**. B is the measured implementation on the experiment branch, not a recommended baseline replacement or release. A benefits default work but regresses all three history trials. B cannot be accepted solely because retired-to-delivery shrinks. Old code/reports remain; no additional change or timed run is implied.

| Adjacent change / workload | Mean Δ | P99 Δ | CPU/request Δ | Heap/request Δ | Trial direction (Mean / P99) |
|---|---:|---:|---:|---:|---|
| H_BEFORE → H_S1 / fixed-default | -8.13% | -47.64% | +7.62% | +17.96% | 2 lower, 1 higher / same |
| H_BEFORE → H_S1 / fixed-history | +39.35% | +136.12% | +30.05% | +16.38% | 3 higher / 3 higher |
| H_S1 → H_AFTER / fixed-default | +34.25% | +133.90% | +15.12% | +0.49% | 1 lower, 2 higher / same |
| H_S1 → H_AFTER / fixed-history | +6.57% | -16.77% | +5.52% | +1.24% | 1 lower, 2 higher / same |

B history pooled P99 falls although 2/3 individual P99 values rise. A pooled raw-request quantile is not an average of trial quantiles. Three hosted repetitions do not permanently rule out a design.

**What A fixes.** Visible-index to notification falls from 5.184 → 0.282 ms. Observed later complete Apply falls from 2.039 ms to zero: none of the 6144 measured A requests waits for later business Apply in this interval. Earlier batch-tail notifications also disappear. This directly verifies removal of the first barrier.

**Why E2E does not follow.** In the same diagnostic population, position 5 saves 11.002 ms while 12 grows by 11.497 ms. State handoff/preceding-entry wait rises from 3.801 to 15.716 ms. Much waiting now occurs before a request starts business work rather than after its own work finishes. A places progress publication and notification in the per-entry serial Apply loop; each publication constructs an administrative snapshot and formats a timestamp. This added per-entry work is source-confirmed, not merely a claim of slow scheduling; its exclusive share of the full 11.497 ms remains unmeasured.

**What B fixes and loses.** Retired-to-delivery falls from 0.941 to 0.535 ms, saving 0.406 ms. Notification-to-decision rises from 1.169 to 2.358 ms, adding 1.189 ms; position 5 therefore regresses from 2.761 to 3.586 ms. The retirement worker still executes callbacks: while it delivers a chunk, later receipts remain unprocessed. Other cleanup and preceding callbacks on that worker explain about 0.206 ms of additional observed overlap; about 0.983 ms of additional remainder is still unattributed. It is not all proven callback or lock time.

### Additional cost: earlier replies change subsequent work

| Workload | Variant | Leader entries | Append batches | Entries/batch | DATA forces | METADATA forces |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 12288 | 938 | 13.100 | 938 | 1347 |
| fixed-default | H_S1 | 12288 | 1549 | 7.933 | 1549 | 1928 |
| fixed-default | H_AFTER | 12288 | 1489 | 8.253 | 1489 | 1864 |
| fixed-history | H_BEFORE | 12288 | 887 | 13.853 | 887 | 1274 |
| fixed-history | H_S1 | 12288 | 1390 | 8.840 | 1390 | 1746 |
| fixed-history | H_AFTER | 12288 | 1311 | 9.373 | 1311 | 1634 |

For the same 12288 default requests, A increases leader append batches from 938 to 1549 and reduces mean batch size from 13.100 to 7.933. History also rises from 887 to 1390 batches. Earlier per-entry replies change closed-loop replenishment cadence; smaller realized batches are measured, while their exclusive latency contribution is not isolated. B has slightly fewer batches than A but worse CPU and default E2E, so batch count alone cannot explain every regression.

These are before/after node scrape deltas; leader coverage is exactly 12288 entries. Scrapes across replicas are sequential: B/default includes one extra follower entry, so three-node counts are not claimed to equal the exact request population. Force counts describe successful log-layer calls, not all host fsync or exclusive device service. J native physical counters are N/A; heap excludes direct/native memory.

[Physical counters](physical-counters.json) · [Trial directions](stage-increments.json) · [Exclusive wait details](delivery-wait-detail.json)

### Why JRaft remains faster and concrete next steps

The pinned JRaft adapter completes the current request Future after business Apply and result encoding, before advancing to the next entry. It returns the same account result. It has no equivalent H per-entry administrative publication, receipt-retirement pipeline and separate result-worker handoff. H callback isolation has correctness/resource-isolation value but costs work; moving arbitrary user callbacks onto State would change the contract. J position 5 is 0.067 ms versus B 3.586 ms, a gap disk/network optimization cannot directly remove.

1. **Reduce per-entry publication cost while retaining per-entry completion.** Move administrative timestamp formatting to snapshot reads; publish immutable index, status, revision and raw time so callbacks still observe published applied progress. Independently validate State serial work, 12.4, CPU/allocation and history E2E. NOT IMPLEMENTED.
2. **Address smaller batches after earlier replies.** Coalesce eligible log work within existing bounded admission/storage mechanisms rather than delaying completed requests to a batch tail again. Validate realized batch size, force counts and low-load P99 with identical successful work; preserve indices, terms and sync durability. NOT RUN.
3. **Do not adopt B as a performance improvement yet.** Changing chunk size eight is insufficient. Correlate ready signal, stripe scheduling, worker start, Group selection and receipt dequeue to explain the remaining roughly 2.052 ms before decision. If callbacks block decisions, review bounded dispatch separation using existing shared resources, preserving callback order, close/failure and exactly-once ownership; no per-Group thread.

These are next-iteration candidates, not changes or measured gains delivered in this run.

## Details: positions 1–12

### 1. Submission / admission queue

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 2.609 / 18.737 | 4.172 / 24.329 | 4.621 / 34.245 | 0.801 / 8.451 | +3.820 ms / +476.92% |

The caller submits into a bounded queue; the request then waits for the protocol owner to take its batch, validate it and reserve log indices.

Requests enter a bounded queue; one protocol owner validates and reserves indices. Admission shares this owner with ACKs, storage receipts and commit checks. J also batches in its Apply consumer, while replicators and disk consumers progress independently; locks, capacity and scheduling still apply. J ends position 1 at log-manager entry, earlier than H index reservation, so owner work cannot explain the entire gap. H already admits batches while earlier disk work runs; the old single-APPEND explanation no longer applies.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Admission is unchanged here. If slow, separate an enqueued request not yet consumed, other owner work and index reservation itself. Target the largest measured child next. Preserve bounded capacity, index ordering and term checks; validate positions 1+9 and E2E to detect displaced waits.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. Accepted to business Apply

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 37.351 / 402.516 | 48.700 / 201.111 | 59.718 / 211.739 | 20.467 / 98.518 | +39.251 ms / +191.77% |

The log is admitted but business computation has not started; replication, durability and business-worker handoff remain.

This is the total admission-to-Apply wait, not separate work. Positions 9 and 12 partition it exactly.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Position 2 is an aggregate wait, not a separate optimization target. Use 9/12 to distinguish pre-commit from pre-Apply waiting and verify per-request closure.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. Business computation

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 0.037 / 0.595 | 0.058 / 0.914 | 0.069 / 1.031 | 0.050 / 1.326 | +0.019 ms / +39.09% |

The state-machine worker computes this account operation.

Both execute the same account algorithm. Wall time alone does not distinguish CPU, caches, JIT, allocation and pauses.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** If computation dominates the gap, correlate account allocation, encoding and same-thread pauses. Remove redundant work without changing account results; validate fixed-input outcomes and agent-free E2E. No algorithm change was tested here.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. Immutable state installation

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 0.030 / 0.560 | 0.041 / 0.753 | 0.042 / 0.781 | 0.040 / 1.173 | +0.001 ms / +3.45% |

Computation is complete; the state machine installs the result as new in-memory business state.

Both install the same business state. A tail in a short method does not establish extra business work; same-thread and allocation evidence are needed.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Preserve state-install order and computed results. If tails dominate, inspect copying, allocation and pause evidence before considering immutable-result reuse. A short method with a long tail does not establish contention. Installation is unchanged here.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. Applied result to observed completion

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 13.763 / 88.973 | 2.761 / 17.741 | 3.586 / 35.501 | 0.067 / 1.641 | +3.520 ms / +5290.86% |

Apply has finished but the caller has not observed its result; notification, receipt retirement and delivery remain.

Both return actual results. H notifies a result stripe after Apply, retires receipts and dispatches; J completes its future from the FSM callback. H isolates callbacks with a handoff and no longer polls commit/Apply.

Tried: A per-entry notification, then B chunked retirement/delivery. Compare adjacent results and children above. Validate local reductions against agent-free E2E, P99 and resources.

**Next step and validation.** A and B test the two batching barriers separately. Target only the remaining large exclusive child: progress publication before notice, result-worker handoff before decision, or other cleanup/callbacks and remainder before delivery. Keep callbacks off State and never succeed before Apply. Further proposals are NOT RUN.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

[Apply notification](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) · [Exclusive evidence](delivery-wait-detail.json)

### 6. Storage setup / queue

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 8.925 / 230.514 | 5.930 / 137.027 | 10.036 / 160.041 | 1.995 / 32.540 | +8.041 ms / +403.03% |

The admitted log batch has not started persistence; task preparation and earlier queued storage work remain.

Earlier storage work can precede an admitted append. The autonomous consumer preserves FIFO dependencies; J also has a log-disk queue.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** If storage queueing rises, compare actual batches and inflight work: earlier results may admit the next work sooner. Preserve FIFO dependencies. A later bounded-batching experiment must include low-load tails and cross-Group fairness; storage batching was not tuned here.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader synchronous log persistence

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 4.157 / 79.215 | 2.938 / 39.339 | 4.973 / 135.780 | 2.008 / 27.850 | +2.965 ms / +147.66% |

The storage worker writes this log batch and forces the information needed for recovery.

H forces log data before recovery metadata; J syncs a RocksDB WriteBatch. Zero-copy or transport changes cannot remove force. Compatible fusion shares eligible metadata publication without permitting pre-durability success.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Compare data/metadata force counts, batch sizes and durations before proposing bounded batching. Do not disable sync, omit recovery information or replace durable success with memory admission. Persistence is unchanged here.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. First send to first successful ACK

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 11.634 / 74.704 | 13.551 / 83.802 | 16.907 / 156.803 | 10.341 / 79.451 | +6.566 ms / +63.50% |

After its first send, the leader waits for follower reception, durability, ACK return and ACK handling.

This includes network, follower queue/disk, ACK return and leader handling, not pure RTT. First-ACK peer identity requires correlation; all-follower averages cannot substitute for it.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Use the identified first-ACK peer to separate outbound transport, follower queue/disk and ACK return. Target the largest confirmed part and preserve W1/batch32. This is not pure network RTT; transport was not changed here.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. Accepted to commit dispatch

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 25.996 / 300.772 | 25.848 / 163.314 | 35.826 / 198.058 | 13.754 / 96.884 | +22.071 ms / +160.47% |

An admitted request waits for first send, durable quorum and commit-task dispatch.

H and J replicate admitted memory logs. H requires leader-local durability and quorum before committing. J counts durable replica votes: two followers can form a three-node majority without the leader-local disk vote. Both still execute Apply and return actual results. Delay can occur before send, while awaiting ACK, or between ACK and commit dispatch. Inspect 9A/9B/9C separately. H records SENT after the replication call returns; The existing implementation defers outer encoding to network poll, potentially moving some cost from 9A into 8.1. Poll can run first, so the transfer is not fixed. Evaluate any 9A reduction alongside 8.1, total 9 and agent-free E2E, CPU and heap allocation.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Inspect pre-send, send-to-ACK and ACK-to-commit-dispatch separately. If result-delivery changes these spans, first check batches and arrival cadence; this is not evidence of a new commit algorithm. Target the largest residual child while preserving local durability, term and quorum requirements.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. Commit storage queue

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 3.594 / 53.902 | 1.431 / 19.770 | 3.033 / 57.420 | N/A | N/A |

The H commit task is dispatched and waits to begin on storage; J has no equivalent independent task.

H persists commit progress after its prerequisite logs; J has no equivalent independent commit-index write in this path. H queue time reflects actual dependencies and consumer scheduling, not a missing J measurement.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Do not remove commit persistence because J has N/A. If queueing remains large, correlate preceding append work, coalesced commits and consumer start to test redundant-work reduction without bypassing log dependencies.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

### 11. Commit metadata persistence

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 2.166 / 28.372 | 2.004 / 19.860 | 3.380 / 131.593 | N/A | N/A |

H storage executes commit work to make committed progress recoverable after a crash; J has no independent equivalent.

H permits Apply after committed progress is recoverable; J has no equivalent standalone task. This also includes worker term/local-position checks. Term lookup uses an in-memory index, not an extra disk read, so 11 is not pure disk service. Compatible fusion may share metadata publication with a following APPEND; 11 remains that commit service span and may overlap 7.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Inspect validation, data/metadata publication and late markers. The full task can extend beyond Apply; identify actual request waiting before optimizing. Never remove durability or change recovery semantics for apparent gains.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

### 12. Commit dispatch to business Apply

| D Mean / P99 ms | A Mean / P99 ms | B Mean / P99 ms | J Mean / P99 ms | B − J Mean |
|---:|---:|---:|---:|---:|
| 11.355 / 89.983 | 22.852 / 107.164 | 23.892 / 168.787 | 6.713 / 36.942 | +17.179 ms / +255.91% |

Commit is dispatched but business work has not started; H waits for commit durability and State handoff, while J waits for its FSM to reach the request.

H includes commit queue, persistence, owner collection and State start; J includes FSM notification/log access and preceding work. Running State may see durable publication before owner receipt collection, so not every request waits for that callback.

This step was not directly changed. Timing gaps are measured; exclusive shares from scheduling/batch interactions remain UNKNOWN. Wall time alone does not identify GC or a unique cause. Preserve semantics and inspect 5/E2E for displaced waiting.

**Next step and validation.** Separate commit readiness, State queueing and preceding business Apply. A changes notification placement and may change State batch cadence; assess 3/4/5 and E2E together. Never add the part of 11 occurring after Apply again.

[Source / timing owner](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## Children: identify specific waits

Admission schema 2 captures one timestamp after a batch drains, before emitting original per-request markers. Parent 1–12 and legacy 1.3/1.4 remain. New 1.1+1.2+1.3v2+1.4v2 and the legacy four spans each equal position 1; do not add the views. Observer lag is a boundary difference, not directly removable production time. Offer is marked at method entry and common drain after method return: 1.3v2 includes offer/drain work, observer cost and pauses, not pure queue residence. J lacks these H-specific markers: UNKNOWN.

### Position 1: corrected and legacy boundaries

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 Driver → runtime 🧵 | 0.133 / 2.109 | 0.241 / 3.984 | UNKNOWN |
| 1.2 Entry → offer marker 🧠 | 0.038 / 0.899 | 0.059 / 1.366 | UNKNOWN |
| 1.3v2 Offer → common batch drain 🧵 | 2.010 / 13.335 | 3.621 / 26.307 | UNKNOWN |
| 1.4v2 Common drain → reservation 🧠 | 0.428 / 4.057 | 0.701 / 8.433 | UNKNOWN |
| 1.3 legacy Offer → per-request drain (alternative view) | 2.129 / 14.282 | 3.797 / 27.738 | UNKNOWN |
| 1.4 legacy Per-request drain → reservation (alternative view) | 0.309 / 3.150 | 0.525 / 7.821 | UNKNOWN |
| Observer boundary lag: common drain → per-request marker (not additive) | 0.119 / 1.634 | 0.176 / 2.405 | UNKNOWN |

### Realized log batches: detect extra work from smaller batches

Count actual leader DURABLE batches covering all 6144 diagnostic entries per variant. Batch count is not fsync count and is separate from agent-free physical counters. J lacks the same batch marker: UNKNOWN.

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 595 | 10.326 |
| H_S1 | 6144 | 758 | 8.106 |
| H_AFTER | 6144 | 750 | 8.192 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### Position 12: queue, durability, collection and State

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 Wait to execute commit 🧵 | 3.594 / 53.902 | 3.033 / 57.420 | UNKNOWN |
| 12.2 Execution/publication observation window 💾🧵 | 2.166 / 28.372 | 3.380 / 131.593 | UNKNOWN |
| 12.3 Callback boundary observed before Apply 🧵 | 1.794 / 23.661 | 4.514 / 36.820 | UNKNOWN |
| 12.4 Published progress → State computation 🧵 | 3.801 / 37.113 | 12.966 / 50.344 | UNKNOWN |

Schema 2 preserves three observed orders. Callback before Apply retains the original four parts. Durable marker ≤ Apply < callback assigns zero to 12.3 and marker-to-Apply to 12.4; the late callback is separate, not a prerequisite wait. Apply before the durable marker makes 12.2 an execution-start-to-Apply observation window with the actual force/publication split UNKNOWN. The marker follows durable publication: late observation does not imply premature Apply. Raw clocks, signed offsets and legacy intersections remain; full parent 10/11 service spans remain unchanged and parent 12 closes exactly.

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 401 / 6144 | 0 / 6144 |
| H_S1 | 339 / 6144 | 1 / 6144 |
| H_AFTER | 261 / 6144 | 0 / 6144 |
| JRAFT | N/A | N/A |

### Positions 8/9: before send, peer and acknowledgement

| Child span | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A Admission → first send 🧵 | 12.885 / 232.299 | 18.166 / 179.835 | 3.166 / 35.830 |
| 9B First send → ACK (position 8) 🌐💾 | 11.634 / 74.704 | 16.907 / 156.803 | 10.341 / 79.451 |
| 9C ACK → commit dispatch 🧵 | 1.476 / 26.387 | 0.752 / 11.336 | 0.248 / 4.357 |
| 8.1 Send → follower entry 🌐 | 2.549 / 8.475 | 3.112 / 9.545 | UNKNOWN |
| 8.2 First-ACK follower queue 🧵 | 0.336 / 1.867 | 0.519 / 3.977 | UNKNOWN |
| 8.3 First-ACK follower persistence 💾 | 5.180 / 69.641 | 7.167 / 149.375 | UNKNOWN |
| 8.4 Follower durable → ACK 🧵 | 0.158 / 1.925 | 0.295 / 2.751 | UNKNOWN |
| 8.5 ACK return → leader handling 🌐🧵 | 3.412 / 14.158 | 5.815 / 29.713 | UNKNOWN |
| 8.3.1 First-ACK follower data force 💾 | 2.740 / 59.745 | 4.069 / 147.703 | UNKNOWN |
| 8.3.2 First-ACK follower metadata force 💾 | 1.261 / 15.467 | 1.138 / 28.171 | UNKNOWN |
| 8.3.3 First-ACK follower directory force 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 Remaining follower persistence work 🧵🧠 | 1.178 / 15.495 | 1.960 / 16.012 | UNKNOWN |
| All-follower queue (separate cohort) | 0.393 / 2.222 | 0.594 / 4.276 | 1.606 / 24.456 |
| All-follower persistence (separate cohort) | 5.886 / 109.889 | 8.232 / 158.028 | 2.645 / 38.718 |
| 12 Previous-business overlap | 1.275 / 15.267 | 2.795 / 13.753 | 2.552 / 17.268 |
| 12 Remaining wait | 10.080 / 89.900 | 21.097 / 167.969 | 4.161 / 27.099 |

9A+9B+9C equal 9 per request. 9C can still include local durability, not solely dispatch scheduling. All-follower samples cannot be added to the first-ACK path. If retries prevent attempt identity, affected full-cohort children remain UNKNOWN while parents/known subsets remain; slow requests are not dropped.

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_S1 | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A: what remains after the local durability marker

This partitions max(first send − local durability marker, 0), not all of 9A. Early sends contribute zero; all requests remain. Window blocking and owner work can coincide; declared priority makes an exclusive accounting view, not exclusive causation. Markers follow durability publication, so pre-marker sends do not directly prove pre-force sends.

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1698 / 6144 | 3.330 / 17.874 |
| H_S1 | 1146 / 6144 | 4.059 / 15.783 |
| H_AFTER | 1210 / 6144 | 4.642 / 22.049 |
| JRAFT | 3075 / 6144 | 0.917 / 7.335 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.829 / 4.946 |
| H_BEFORE | pump other (`PUMP_OTHER`) | 0.231 / 2.256 |
| H_BEFORE | previous outbound (`PREVIOUS_OUTBOUND`) | 0.230 / 3.977 |
| H_BEFORE | inbox append (`INBOX_APPEND`) | 0.202 / 3.088 |
| H_BEFORE | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.189 / 1.793 |
| H_BEFORE | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.185 / 1.922 |
| H_BEFORE | commit check (`COMMIT_CHECK`) | 0.171 / 2.053 |
| H_BEFORE | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.155 / 2.437 |
| H_BEFORE | current preparation (`CURRENT_PREPARATION`) | 0.136 / 1.534 |
| H_BEFORE | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.111 / 1.567 |
| H_BEFORE | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.110 / 1.602 |
| H_BEFORE | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.102 / 1.780 |
| H_BEFORE | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.081 / 1.616 |
| H_BEFORE | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.080 / 0.776 |
| H_BEFORE | current publication (`CURRENT_PUBLICATION`) | 0.079 / 0.986 |
| H_BEFORE | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.076 / 1.195 |
| H_BEFORE | inbox ack (`INBOX_ACK`) | 0.060 / 1.257 |
| H_BEFORE | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.059 / 0.865 |
| H_BEFORE | window transition (`WINDOW_TRANSITION`) | 0.049 / 0.780 |
| H_BEFORE | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.043 / 1.223 |
| H_BEFORE | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.035 / 0.551 |
| H_BEFORE | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.030 / 0.299 |
| H_BEFORE | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.017 / 0.377 |
| H_BEFORE | other preparation (`OTHER_PREPARATION`) | 0.013 / 0.251 |
| H_BEFORE | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.012 / 0.294 |
| H_BEFORE | owner other (`OWNER_OTHER`) | 0.010 / 0.213 |
| H_BEFORE | inbox batch (`INBOX_BATCH`) | 0.010 / 0.233 |
| H_BEFORE | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.008 / 0.059 |
| H_BEFORE | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.005 / 0.118 |
| H_BEFORE | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.085 |
| H_BEFORE | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.002 / 0.134 |
| H_BEFORE | storage completion (`STORAGE_COMPLETION`) | 0.002 / 0.000 |
| H_BEFORE | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.000 |
| H_BEFORE | other publication (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_BEFORE | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.000 |
| H_BEFORE | owner entry (`OWNER_ENTRY`) | 0.000 / 0.000 |
| H_AFTER | previous ack before receive (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.109 / 7.030 |
| H_AFTER | inbox append (`INBOX_APPEND`) | 0.435 / 4.538 |
| H_AFTER | pump other (`PUMP_OTHER`) | 0.370 / 3.332 |
| H_AFTER | commit check (`COMMIT_CHECK`) | 0.270 / 2.755 |
| H_AFTER | previous follower force metadata (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.241 / 1.690 |
| H_AFTER | current preparation (`CURRENT_PREPARATION`) | 0.196 / 2.146 |
| H_AFTER | previous outbound (`PREVIOUS_OUTBOUND`) | 0.192 / 4.869 |
| H_AFTER | previous ack inbox wait commit check (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.162 / 2.279 |
| H_AFTER | current publication (`CURRENT_PUBLICATION`) | 0.158 / 1.304 |
| H_AFTER | previous ack inbox wait inbox append (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.155 / 2.749 |
| H_AFTER | inbox ack (`INBOX_ACK`) | 0.152 / 1.812 |
| H_AFTER | previous ack inbox wait storage completion (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.144 / 2.207 |
| H_AFTER | previous ack inbox wait owner other (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.142 / 2.111 |
| H_AFTER | previous ack processing (`PREVIOUS_ACK_PROCESSING`) | 0.116 / 1.642 |
| H_AFTER | previous follower force data (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.113 / 2.520 |
| H_AFTER | previous follower io other (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.110 / 1.914 |
| H_AFTER | previous ack inbox wait outside owner (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.092 / 1.976 |
| H_AFTER | window transition (`WINDOW_TRANSITION`) | 0.086 / 1.623 |
| H_AFTER | previous ack inbox wait inbox ack (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.081 / 1.762 |
| H_AFTER | previous ack inbox wait pump other (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.072 / 1.659 |
| H_AFTER | previous follower completion (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.049 / 0.800 |
| H_AFTER | previous ack admission wait (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.044 / 1.178 |
| H_AFTER | other preparation (`OTHER_PREPARATION`) | 0.036 / 0.997 |
| H_AFTER | previous follower queue (`PREVIOUS_FOLLOWER_QUEUE`) | 0.035 / 0.733 |
| H_AFTER | owner other (`OWNER_OTHER`) | 0.028 / 0.735 |
| H_AFTER | previous ack inbox wait inbox batch (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.021 / 0.582 |
| H_AFTER | inbox batch (`INBOX_BATCH`) | 0.014 / 0.075 |
| H_AFTER | previous ack admission work (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.010 / 0.059 |
| H_AFTER | previous ack inbox wait preparation (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 / 0.092 |
| H_AFTER | previous ack inbox wait publication (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.003 / 0.055 |
| H_AFTER | storage completion (`STORAGE_COMPLETION`) | 0.002 / 0.091 |
| H_AFTER | previous ack inbox wait owner entry (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.001 / 0.011 |
| H_AFTER | previous ack inbox wait heartbeat (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.000 / 0.000 |
| H_AFTER | other publication (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_AFTER | outside owner queued (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.001 |
| H_AFTER | owner entry (`OWNER_ENTRY`) | 0.000 / 0.001 |
| H_AFTER | heartbeat (`HEARTBEAT`) | 0.000 / 0.000 |
| JRAFT | j before preparation (`J_BEFORE_PREPARATION`) | 0.647 / 5.427 |
| JRAFT | j send preparation (`J_SEND_PREPARATION`) | 0.270 / 3.886 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

## Position 5 across all three checkpoints

```mermaid
flowchart LR
  subgraph D["D: Before"]
    direction TB
    D1["🧠 Installed → visible applied index<br/>0.090 / 1.198 ms Mean / P99"]
    D2["🧵 Visible → notification (batch tail/progress publication)<br/>5.184 / 52.072 ms Mean / P99"]
    D3["🧵 Notification → response decision<br/>3.371 / 28.651 ms Mean / P99"]
    D4["🧠 Decision → this receipt retired/enqueued<br/>0.133 / 1.427 ms Mean / P99"]
    D5["🧵 Retired/enqueued → actual delivery<br/>4.952 / 28.816 ms Mean / P99"]
    D6["🧵 Delivery → caller completion<br/>0.034 / 0.663 ms Mean / P99"]
    D1 --> D2 --> D3 --> D4 --> D5 --> D6
  end
  subgraph A["A: Per-entry Apply notice"]
    direction TB
    A1["🧠 Installed → visible applied index<br/>0.165 / 2.481 ms Mean / P99"]
    A2["🧵 Visible → notification (batch tail/progress publication)<br/>0.282 / 2.737 ms Mean / P99"]
    A3["🧵 Notification → response decision<br/>1.169 / 6.016 ms Mean / P99"]
    A4["🧠 Decision → this receipt retired/enqueued<br/>0.144 / 1.539 ms Mean / P99"]
    A5["🧵 Retired/enqueued → actual delivery<br/>0.941 / 10.693 ms Mean / P99"]
    A6["🧵 Delivery → caller completion<br/>0.060 / 1.048 ms Mean / P99"]
    A1 --> A2 --> A3 --> A4 --> A5 --> A6
  end
  subgraph B["B: Plus chunked delivery"]
    direction TB
    B1["🧠 Installed → visible applied index<br/>0.183 / 2.677 ms Mean / P99"]
    B2["🧵 Visible → notification (batch tail/progress publication)<br/>0.288 / 2.767 ms Mean / P99"]
    B3["🧵 Notification → response decision<br/>2.358 / 29.983 ms Mean / P99"]
    B4["🧠 Decision → this receipt retired/enqueued<br/>0.168 / 2.078 ms Mean / P99"]
    B5["🧵 Retired/enqueued → actual delivery<br/>0.535 / 6.650 ms Mean / P99"]
    B6["🧵 Delivery → caller completion<br/>0.054 / 0.906 ms Mean / P99"]
    B1 --> B2 --> B3 --> B4 --> B5 --> B6
  end
  D ~~~ A ~~~ B
```

![Delivery](delivery.en.svg)

[Mermaid](delivery.en.mmd)

## Cold first writes and deeper children

Three fresh-JVM first writes per engine/probe profile. There is no previous business write, but startup includes election/NO_OP. With only three samples, P99/TPS are N/A and are not pooled with sustained load. Method self excludes observed children but includes unobserved calls, observer work and pauses; it is not CPU-instruction atomic cost.

Old/new internal classes are recorded only when present and invoked. Legacy PeerProtocolCodec.encode and new Encoding.writeTo are different implementation paths; a missing method is not zero time or evidence of acceleration. Compare common parent spans and agent-free E2E.

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 33.569 |
| probe-free | JRAFT | 1 | 16.789 |
| probe-free | JRAFT | 2 | 11.778 |
| probe-free | HYPERRAFT | 2 | 43.349 |
| probe-free | HYPERRAFT | 3 | 31.358 |
| probe-free | JRAFT | 3 | 16.337 |
| diagnostic | HYPERRAFT | 1 | 77.610 |
| diagnostic | JRAFT | 1 | 23.520 |
| diagnostic | JRAFT | 2 | 23.583 |
| diagnostic | HYPERRAFT | 2 | 76.163 |
| diagnostic | HYPERRAFT | 3 | 112.600 |
| diagnostic | JRAFT | 3 | 25.400 |

### HYPERRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 24.249 | 24.249 | `io.hyperraft.server.write.GroupWrites.accept` 18.640; `io.hyperraft.server.write.GroupWrites.receipt` 2.226; `UNOBSERVED` 1.378; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.098; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.371; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.217; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.167; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.034; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.027; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 24.249 → 24.765 | 0.516 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.356; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.160 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 24.765 → 25.655 | 0.890 | `UNOBSERVED` 0.890 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 25.655 → 26.236 | 0.580 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.294; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.165; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.073; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009 |
| 3.1 🧮🧠 Business computation begin → end | 67.312 → 69.496 | 2.184 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.132; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 69.496 → 72.212 | 2.715 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.624; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.038; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.013; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 72.212 → 73.178 | 0.967 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.397; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.313; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.162; `io.hyperraft.runtime.state.WriteApplication.applied` 0.032; `UNOBSERVED` 0.023; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply marker → result publication | 73.178 → 73.354 | 0.176 | `UNOBSERVED` 0.176 |
| 5.3 🧵 Result published → result worker consumes | 73.354 → 73.567 | 0.213 | `UNOBSERVED` 0.213 |
| 5.4 🧵🧠 Result consumed → response decision | 73.567 → 73.619 | 0.052 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.044; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 73.619 → 75.276 | 1.657 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.641; `io.hyperraft.server.write.PendingWrites.finish` 0.319; `io.hyperraft.server.write.WriteReceipt.outcome` 0.303; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.220; `io.hyperraft.server.write.WriteDeadlines.remove` 0.038; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.031; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.021; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.021; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.close` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 75.276 → 77.610 | 2.334 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.913; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.654; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.253; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.214; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.190; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.042; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.observability.metric.ClientObservation.completed` 0.018; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014 |
| 6.1 🧵 Admission → append storage start | 26.236 → 57.390 | 31.155 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.282; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.425; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.217; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 2.397; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.792; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.104; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.072; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.938; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.597; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.560; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.519; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.054; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.043; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.013; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 57.390 → 59.663 | 2.273 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.523; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.459; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.059; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.055; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.042; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogSegment.append` 0.028; `io.hyperraft.storage.log.FileLogStorage.append` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 26.236 → 51.354 | 25.118 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.282; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.425; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.205; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.104; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.072; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.573; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.334; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.018; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.014; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.008; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 51.354 → 61.380 | 10.026 | `UNOBSERVED` 10.026 |
| 9.3 🧵💾 First ACK → commit dispatch | 61.380 → 61.551 | 0.171 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.080; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.042; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.040; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002 |
| 8.1 🌐 First-send marker → follower handling | 51.354 → 51.976 | 0.622 | `UNOBSERVED` 0.622 |
| 8.2 🧵 Follower handling → storage start | 51.976 → 52.414 | 0.438 | `UNOBSERVED` 0.438 |
| 8.3 💾🧵 Follower storage start → durable marker | 52.414 → 56.071 | 3.657 | `io.hyperraft.storage.file.DurableFileIo$1.write` 1.474; `io.hyperraft.storage.file.DurableFileIo$1.force` 1.317; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.551; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.079; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.076; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 56.071 → 56.190 | 0.119 | `UNOBSERVED` 0.119 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 56.190 → 61.380 | 5.189 | `UNOBSERVED` 5.189 |
| 10.1 🧵 Commit dispatch → execution start | 61.551 → 61.778 | 0.227 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.143; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.023; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.010; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 61.778 → 62.449 | 0.672 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.334; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.249; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.016; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 62.449 → 64.209 | 1.759 | `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.647; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.581; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.204; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.078; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.062; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.050; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.033; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.011; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.007; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.server.write.WriteNotice.signal` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 64.209 → 67.312 | 3.103 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.403; `UNOBSERVED` 0.649; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.019; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 54.381 → 57.299 | 2.918 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.655; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.593; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.459; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.053; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.025; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 52.414 → 56.071 | 3.657 | `io.hyperraft.storage.file.DurableFileIo$1.write` 1.474; `io.hyperraft.storage.file.DurableFileIo$1.force` 1.317; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.551; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.079; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.076; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -3.103 ms, durable marker − Apply = -4.863 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 0.628 |
| driverToRuntime | 24.249 |
| offerToBatchDrain | 0.842 |
| serverToOffer | 0.516 |
| Observer marker lag (not additive) | 0.048 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 23.568 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.681 |
| 5.5 | `UNOBSERVED` | 0.662 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.249 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.055 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.031 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.650 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 2.334 |

### JRAFT / 1

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 4.484 | 4.484 | `io.hyperraft.benchmark.account.AccountCodec.encode` 1.689; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.967; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.771; `UNOBSERVED` 0.770; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.118; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.103; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.043; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.016; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 After apply call → log-manager admission | 4.484 → 4.650 | 0.166 | `UNOBSERVED` 0.088; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.078 |
| 3.1 🧮🧠 Business computation begin → end | 19.566 → 20.218 | 0.652 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.554; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.063; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 20.218 → 22.122 | 1.904 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.851; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.630; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.365; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.013; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.011 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 22.122 → 23.520 | 1.398 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.386; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.316; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.191; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.159; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.139; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.087; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.028; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.019; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.017; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.012 |
| 6.1 🧵 Admission → append storage start | 4.650 → 8.010 | 3.360 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.280; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.069; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.005 |
| 7.1 💾🧵 Append start → durable marker | 8.010 → 10.623 | 2.613 | `org.rocksdb.RocksDB.write` 1.992; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.488; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.043; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 Admission → first send | 4.650 → 9.924 | 5.274 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.961; `UNOBSERVED` 1.201; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.101; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 9.924 → 16.587 | 6.663 | `UNOBSERVED` 6.663 |
| 9.3 🧵💾 First ACK → commit dispatch | 16.587 → 16.654 | 0.067 | `UNOBSERVED` 0.067 |
| 8.1 🌐💾 First send → first ACK (full 8) | 9.924 → 16.587 | 6.663 | `UNOBSERVED` 6.663 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 16.654 → 19.566 | 2.912 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.151; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.596; `UNOBSERVED` 0.119; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.027; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 14.676 → 15.108 | 0.432 | `org.rocksdb.RocksDB.write` 0.323; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.044; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.028; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.015; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 15.642 → 17.849 | 2.207 | `org.rocksdb.RocksDB.write` 2.111; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.006 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.484 |

### JRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 3.397 | 3.397 | `io.hyperraft.benchmark.JraftAccountReplica.append` 0.956; `UNOBSERVED` 0.765; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.632; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.450; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.268; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.173; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.102; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.045; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.007 |
| 1.2 🧵 After apply call → log-manager admission | 3.397 → 3.397 | 0.000 |  |
| 3.1 🧮🧠 Business computation begin → end | 19.109 → 19.763 | 0.655 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.589; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountComputation.result` 0.014 |
| 4.1 🧠 Computation done → state installed | 19.763 → 21.390 | 1.627 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.759; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.463; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.339; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.019; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.015 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 21.390 → 23.583 | 2.193 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.586; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.564; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.378; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.163; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.159; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.119; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.118; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.020; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.012; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.011 |
| 6.1 🧵 Admission → append storage start | 3.397 → 6.767 | 3.369 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.922; `UNOBSERVED` 0.336; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.099; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 7.1 💾🧵 Append start → durable marker | 6.767 → 7.346 | 0.579 | `org.rocksdb.RocksDB.write` 0.420; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.059; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.008 |
| 9.1 🧵🧠 Admission → first send | 3.397 → 9.381 | 5.984 | `UNOBSERVED` 2.951; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.922; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.099; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 9.381 → 15.020 | 5.639 | `UNOBSERVED` 5.639 |
| 9.3 🧵💾 First ACK → commit dispatch | 15.020 → 15.063 | 0.043 | `UNOBSERVED` 0.043 |
| 8.1 🌐💾 First send → first ACK (full 8) | 9.381 → 15.020 | 5.639 | `UNOBSERVED` 5.639 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 15.063 → 19.109 | 4.046 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.538; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.609; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.428; `UNOBSERVED` 0.328; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.128; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 12.915 → 13.501 | 0.586 | `org.rocksdb.RocksDB.write` 0.455; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.061; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.030; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.019; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `UNOBSERVED` 0.008 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 13.203 → 14.355 | 1.152 | `org.rocksdb.RocksDB.write` 1.073; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.024; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.011; `UNOBSERVED` 0.006 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.397 |

### HYPERRAFT / 2

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 14.069 | 14.069 | `io.hyperraft.server.write.GroupWrites.accept` 11.485; `io.hyperraft.server.write.GroupWrites.receipt` 1.085; `UNOBSERVED` 0.626; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.366; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.165; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.158; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.047; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.028; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.023; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.022; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.006; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 14.069 → 14.274 | 0.204 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.186; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.018 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 14.274 → 16.025 | 1.751 | `UNOBSERVED` 1.751 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 16.025 → 20.399 | 4.374 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 2.962; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.199; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.168; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009 |
| 3.1 🧮🧠 Business computation begin → end | 64.488 → 65.792 | 1.304 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 1.082; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.208; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.010; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005 |
| 4.1 🧠 Computation done → state installed | 65.792 → 66.760 | 0.968 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.373; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.309; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.253; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.014; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.002 |
| 5.1 🧠 State installed → Apply marker | 66.760 → 69.435 | 2.675 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.346; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.227; `io.hyperraft.runtime.state.WriteApplication.applied` 0.030; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.019; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.018; `UNOBSERVED` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.015; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply marker → result publication | 69.435 → 70.070 | 0.635 | `UNOBSERVED` 0.635 |
| 5.3 🧵 Result published → result worker consumes | 70.070 → 70.399 | 0.329 | `UNOBSERVED` 0.329 |
| 5.4 🧵🧠 Result consumed → response decision | 70.399 → 70.446 | 0.047 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.037; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 70.446 → 72.724 | 2.278 | `io.hyperraft.server.write.WriteReceipt.delivery` 1.326; `io.hyperraft.server.write.PendingWrites.finish` 0.371; `io.hyperraft.server.write.WriteReceipt.outcome` 0.317; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.150; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.028; `io.hyperraft.server.write.WriteDeadlines.remove` 0.017; `io.hyperraft.runtime.state.WriteApplication.close` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.009; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteReceipt.close` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 72.724 → 76.163 | 3.439 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.656; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.143; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.424; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.073; `io.hyperraft.observability.metric.ClientObservation.completed` 0.040; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.036; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.018; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 20.399 → 51.722 | 31.323 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.530; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 2.360; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.353; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.927; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.735; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.346; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.988; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.651; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.270; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.266; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.214; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.176; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.100; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.059; `UNOBSERVED` 0.054; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.035; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.023; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.011; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.010; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.008; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.008; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 51.722 → 53.197 | 1.475 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.658; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.218; `io.hyperraft.storage.log.FileLogStorage.append` 0.180; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.176; `io.hyperraft.storage.log.LogSegment.append` 0.077; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.065; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.041; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.006; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 20.399 → 47.710 | 27.312 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.530; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 2.360; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.353; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.917; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.988; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.651; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.218; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.099; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.056; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.035; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.014; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 47.710 → 56.057 | 8.346 | `UNOBSERVED` 8.346 |
| 9.3 🧵💾 First ACK → commit dispatch | 56.057 → 56.930 | 0.873 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.330; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.326; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.205; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.008; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002 |
| 8.1 🌐 First-send marker → follower handling | 47.710 → 49.382 | 1.672 | `UNOBSERVED` 1.672 |
| 8.2 🧵 Follower handling → storage start | 49.382 → 49.710 | 0.328 | `UNOBSERVED` 0.328 |
| 8.3 💾🧵 Follower storage start → durable marker | 49.710 → 51.242 | 1.532 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.044; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.134; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.082; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.057; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 Follower durable marker → ACK send | 51.242 → 51.457 | 0.215 | `UNOBSERVED` 0.215 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 51.457 → 56.057 | 4.600 | `UNOBSERVED` 4.600 |
| 10.1 🧵 Commit dispatch → execution start | 56.930 → 57.793 | 0.863 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.196; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.187; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.146; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.129; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.099; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.036; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.014; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 57.793 → 58.626 | 0.834 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.378; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.269; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.114; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 58.626 → 60.411 | 1.785 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.364; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.306; `io.hyperraft.server.write.WriteNotice.signal` 0.296; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.151; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.115; `UNOBSERVED` 0.093; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.089; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.061; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.049; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.048; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.046; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.033; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.022; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.016; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.009; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 60.411 → 64.488 | 4.076 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.753; `UNOBSERVED` 1.309; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.007; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.006; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 50.077 → 52.453 | 2.376 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.938; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.093; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.066; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.049; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.046; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.027; `io.hyperraft.storage.log.LogSegment.append` 0.025; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 49.710 → 51.242 | 1.532 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.044; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.134; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.082; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.057; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -4.076 ms, durable marker − Apply = -5.861 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 4.704 |
| driverToRuntime | 14.069 |
| offerToBatchDrain | 1.421 |
| serverToOffer | 0.204 |
| Observer marker lag (not additive) | 0.330 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 13.712 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.357 |
| 5.5 | `UNOBSERVED` | 0.695 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.162 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.058 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.022 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 1.332 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 3.439 |

### HYPERRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 Driver start → runtime entry | 0.000 → 31.049 | 31.049 | `io.hyperraft.server.write.GroupWrites.accept` 25.935; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 1.765; `UNOBSERVED` 1.062; `io.hyperraft.server.write.GroupWrites.receipt` 0.872; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.680; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.322; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.257; `io.hyperraft.server.write.WriteResultStripe.accept` 0.043; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.025; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.024; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.019; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.006; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 Runtime entry → offer call | 31.049 → 35.010 | 3.962 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 2.295; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 1.667 |
| 1.3 🧵 Offer call → per-request drain marker (legacy) | 35.010 → 40.250 | 5.240 | `UNOBSERVED` 5.240 |
| 1.4 🧵🧠 Per-request drain marker → index reservation | 40.250 → 47.217 | 6.967 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 3.825; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.973; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.957; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.165; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.027; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.010; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010 |
| 3.1 🧮🧠 Business computation begin → end | 95.303 → 107.374 | 12.071 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 12.049; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.006; `io.hyperraft.benchmark.account.AccountComputation.result` 0.003 |
| 4.1 🧠 Computation done → state installed | 107.374 → 109.955 | 2.581 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.735; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.823; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.008; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 🧠 State installed → Apply marker | 109.955 → 110.549 | 0.595 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.339; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.150; `UNOBSERVED` 0.029; `io.hyperraft.runtime.state.WriteApplication.applied` 0.028; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.016; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply marker → result publication | 110.549 → 110.627 | 0.077 | `UNOBSERVED` 0.077 |
| 5.3 🧵 Result published → result worker consumes | 110.627 → 110.917 | 0.290 | `UNOBSERVED` 0.290 |
| 5.4 🧵🧠 Result consumed → response decision | 110.917 → 110.972 | 0.056 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.047; `io.hyperraft.server.write.PendingWrites.drain` 0.003; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 Response decision → delivery start (receipt retirement) | 110.972 → 111.437 | 0.465 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.163; `io.hyperraft.server.write.PendingWrites.finish` 0.099; `io.hyperraft.server.write.WriteReceipt.outcome` 0.085; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.020; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.018; `io.hyperraft.server.write.WriteDeadlines.remove` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.runtime.state.WriteApplication.close` 0.011; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.009; `io.hyperraft.server.write.WriteReceipt.close` 0.008; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.007; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.004; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 Delivery start → caller observes result | 111.437 → 112.600 | 1.163 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.801; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.120; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.115; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.035; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.observability.metric.ClientObservation.completed` 0.017; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.016; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.012; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 Admission → append storage start | 47.217 → 82.637 | 35.420 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.608; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.602; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.555; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 3.178; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 2.236; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.525; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.889; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.607; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.322; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.225; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.139; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.128; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.109; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.099; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.044; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.038; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.017; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002 |
| 7.1 💾🧵 Append start → durable marker | 82.637 → 84.395 | 1.758 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.815; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.485; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.154; `io.hyperraft.storage.log.FileLogStorage.append` 0.111; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.073; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.041; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 Admission → first send | 47.217 → 79.395 | 32.178 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.608; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.595; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.555; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 3.178; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 2.236; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.574; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.128; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.128; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.099; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.015; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 79.395 → 90.279 | 10.884 | `UNOBSERVED` 10.884 |
| 9.3 🧵💾 First ACK → commit dispatch | 90.279 → 90.485 | 0.206 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.134; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.062; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 First-send marker → follower handling | 79.395 → 84.912 | 5.516 | `UNOBSERVED` 5.516 |
| 8.2 🧵 Follower handling → storage start | 84.912 → 85.195 | 0.283 | `UNOBSERVED` 0.283 |
| 8.3 💾🧵 Follower storage start → durable marker | 85.195 → 87.841 | 2.646 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.294; `io.hyperraft.storage.log.LogMetadataJournal.force` 1.053; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.073; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.4 🧵 Follower durable marker → ACK send | 87.841 → 88.021 | 0.180 | `UNOBSERVED` 0.180 |
| 8.5 🌐🧵 ACK send → leader handles ACK | 88.021 → 90.279 | 2.259 | `UNOBSERVED` 2.259 |
| 10.1 🧵 Commit dispatch → execution start | 90.485 → 90.637 | 0.152 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.028; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.025; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `UNOBSERVED` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001 |
| 11.1 💾🧠 Commit execution → durable marker (full 11) | 90.637 → 91.610 | 0.973 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.862; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.025; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.007; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 Durable marker → callback boundary before Apply | 91.610 → 91.914 | 0.303 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.162; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.054; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.038; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.015; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.001 |
| 12.4 🧵 Last relevant marker → business start (own callback may be later) | 91.914 → 95.303 | 3.390 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.831; `UNOBSERVED` 0.522; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.016; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 85.556 → 88.308 | 2.752 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.491; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.089; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.040; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.021; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.016; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.013; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.010; `io.hyperraft.storage.log.LogSegment.append` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 85.195 → 87.841 | 2.646 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.294; `io.hyperraft.storage.log.LogMetadataJournal.force` 1.053; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.073; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.030; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |

Commit order: `CALLBACK_BEFORE_APPLY`; callback − Apply = -3.390 ms, durable marker − Apply = -3.693 ms. Positive means observation after business start, outside this request wait. Position 12 uses `['10.1', '11.1', '12.3', '12.4']`; full 11.1 remains separate.


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 7.012 |
| driverToRuntime | 31.049 |
| offerToBatchDrain | 5.195 |
| serverToOffer | 3.962 |
| Observer marker lag (not additive) | 0.045 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 30.774 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.274 |
| 5.5 | `UNOBSERVED` | 0.183 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.032 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.054 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.001 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.019 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.169 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.003 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 1.163 |

### JRAFT / 3

Each row names endpoints and actual offsets from request start. Icons indicate the interval scope, not a bottleneck inferred from method names. Add only within the same parent: 9.2 equals 8, 8.F is parallel follower work, and 12.2—when present—is the request-window alternative to full 11.1; never add both.

| Child / endpoints and resource | Begin → end (request-relative ms) | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵 Submit → apply return or earlier admission | 0.000 → 3.881 | 3.881 | `com.alipay.sofa.jraft.core.NodeImpl.apply` 1.693; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.803; `UNOBSERVED` 0.741; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.373; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.112; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.085; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.048; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.016; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.010 |
| 1.2 🧵 After apply call → log-manager admission | 3.881 → 4.140 | 0.259 | `UNOBSERVED` 0.180; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.079 |
| 3.1 🧮🧠 Business computation begin → end | 16.579 → 18.053 | 1.474 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.878; `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.563; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.013 |
| 4.1 🧠 Computation done → state installed | 18.053 → 21.822 | 3.769 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.834; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.153; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.715; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.014; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.010 |
| 5.1 🧵🧠 Installed → caller observes result (full 5) | 21.822 → 25.400 | 3.577 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.536; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.352; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.192; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.148; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.137; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.078; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.029; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.028; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.018; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.011 |
| 6.1 🧵 Admission → append storage start | 4.140 → 6.898 | 2.759 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.529; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.217; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.006 |
| 7.1 💾🧵 Append start → durable marker | 6.898 → 11.437 | 4.539 | `org.rocksdb.RocksDB.write` 3.856; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.490; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.097; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.057; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.028; `UNOBSERVED` 0.010 |
| 9.1 🧵🧠 Admission → first send | 4.140 → 8.944 | 4.805 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.529; `UNOBSERVED` 1.604; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.659; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.006; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.006 |
| 9.2 🌐💾 First send → first ACK (same as 8) | 8.944 → 15.371 | 6.426 | `UNOBSERVED` 6.426 |
| 9.3 🧵💾 First ACK → commit dispatch | 15.371 → 15.405 | 0.034 | `UNOBSERVED` 0.034 |
| 8.1 🌐💾 First send → first ACK (full 8) | 8.944 → 15.371 | 6.426 | `UNOBSERVED` 6.426 |
| 12.1 🧵 Commit dispatch → FSM computation (full 12) | 15.405 → 16.579 | 1.174 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.511; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.440; `UNOBSERVED` 0.179; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.027; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004 |
| 8.F1 💾🧵 Independent follower storage view; overlaps 8, not additive | 14.020 → 14.529 | 0.509 | `org.rocksdb.RocksDB.write` 0.412; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.028; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.014; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 Independent follower storage view; overlaps 8, not additive | 13.971 → 14.834 | 0.863 | `org.rocksdb.RocksDB.write` 0.600; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.204; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.023; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.016; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.013; `UNOBSERVED` 0.008 |

The explicit 5.5/5.6 operation view is an alternative to self accounting above; do not add both. UNOBSERVED means no matching operation probe, not no execution.

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.881 |

Complete calls, CPU values and JVM overlaps remain in single-summary.json. Temporal JVM overlap is correlation, not additive time or automatic causation.


Old reports are preserved; multi-host, soak and alternative change orders are NOT_RUN.
