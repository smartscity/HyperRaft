# Current normal-write performance: overview → twelve positions

Report date 2026-11-07; HEAD f934ced, measured source 7a8dd64 on 2026-11-05. Commit/worktree comparison confirms identical production, build and harness; documentation differs. Existing measurements apply to current code; no new benchmark. Default is combined W1; W2 and COMMIT_ONLY are controls.

[Actions 42042523520 · attempt 2](https://github.com/smartscity/HyperRaft/actions/runs/42042523520)

## 1. Overview: E2E and core resource positions

W1 probe-free mean is about twice JRaft. Execution PASS; broad combined gains NOT_MET. Main diagnostic gaps are admission and pre-commit progress; neither network nor disk alone is established as the cause.

| Load / window | HyperRaft Mean / P99 / P99.9 ms | JRaft Mean / P99 / P99.9 ms | H Mean Δ |
|---|---:|---:|---:|
| fixed-default / W1 | 20.198 / 56.407 / 77.637 | 9.949 / 24.711 / 30.653 | +103.02% |
| fixed-default / W2 | 18.642 / 49.990 / 67.445 | 11.094 / 26.243 / 36.803 | +68.04% |
| fixed-history / W1 | 14.697 / 24.445 / 29.752 | 7.499 / 15.672 / 27.861 | +95.98% |
| fixed-history / W2 | 13.276 / 25.647 / 36.575 | 6.801 / 16.845 / 20.257 | +95.21% |

| Load / window | HyperRaft TPS | JRaft TPS |
|---|---:|---:|
| fixed-default / W1 | 3091.0 | 5955.7 |
| fixed-default / W2 | 3332.7 | 5325.1 |
| fixed-history / W1 | 4290.4 | 8036.0 |
| fixed-history / W2 | 4744.8 | 8647.8 |

Throughput is total successes / total measured duration across three rounds, not peak capacity.

Core positions use separate diagnostic samples, Mean / P99 ms, **not an additive resource bill**. Network includes follower persistence/ACK handling; disk includes software. Pure RTT, device service and exclusive JVM/GC/preemption time UNKNOWN.

| Core position | Step | HyperRaft | JRaft |
|---|---:|---:|---:|
| Memory queue / admission | 1 | 8.905 / 55.844 | 1.172 / 7.467 |
| Shared I/O queue | 6 | 1.715 / 9.908 | 0.725 / 4.260 |
| Leader disk durability | 7 | 4.274 / 9.502 | 1.416 / 5.058 |
| Network + follower disk + ACK | 8 | 12.849 / 28.171 | 9.446 / 22.535 |
| Accepted to commit dispatch (composite) | 9 | 25.692 / 48.357 | 11.846 / 27.058 |
| Commit task queue | 10 | 0.577 / 2.984 | N/A |
| Commit metadata durability | 11 | 2.286 / 6.511 | N/A |
| Commit dispatch to Apply (composite) | 12 | 12.537 / 76.518 | 12.134 / 48.810 |
| CPU business computation | 3 | 0.083 / 1.429 | 0.077 / 2.047 |
| Memory state installation | 4 | 0.055 / 1.009 | 0.065 / 1.906 |
| Result completion / observation | 5 | 2.018 / 11.263 | 0.122 / 3.320 |

![Overview](overview.en.svg)

Diagnostic E2E H 49.291 / 132.162 ms, J 25.415 / 69.102 ms. Same-request means on 1→9→12→3→4→5 are additive; 2=9+12. Mean gap about 23.876 ms; 1/9 contribute 7.733/13.846 ms, about 90.4%. This locates gaps, not exclusive resource causes. 6/7/8 nest in 9, 10/11 in 12; do not double-count/add P99 or subtract diagnostics from probe-free results.

```mermaid
flowchart LR
  subgraph H["HyperRaft COMMIT + wake + order"]
    direction TB
    H1["1. Submission / admission queue<br/>8.905 / 55.844 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>25.692 / 48.357 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>12.537 / 76.518 ms<br/>Commit persistence / Apply scheduling"]
    H3["3. Business computation<br/>0.083 / 1.429 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.055 / 1.009 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>2.018 / 11.263 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>1.172 / 7.467 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>11.846 / 27.058 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>12.134 / 48.810 ms<br/>Prior Apply / scheduling"]
    J3["3. Business computation<br/>0.077 / 2.047 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.065 / 1.906 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.122 / 3.320 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#2075bc,color:#18334a
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H12,H3,H4,H5 hyper
  class J1,J9,J12,J3,J4,J5 jraft
  class H1,H9 focus
```

[Rendered flow](flow.en.svg)


[Boundary definitions and reducers](../../../../scripts/benchmark/normal_stage_analysis.py) · [Raw per-position statistics](../2026-11-05-commit-wakeup/review-data.json)

## 2. Detail: twelve causes, proposals and dispositions

Partial confirmation is not complete causality. UNKNOWN is unresolved; N/A is no equivalent measurement, not zero. **No gain here is not permanent rejection.** T IDs refer to section 3.

### 1. Submission / admission queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 8.905 / 55.844 | 1.172 / 7.467 | +7.733 ms / +659.99% |

- **Cause status/evidence**：Partly confirmed: one storage slot blocks ordinary appends; residence 7.909 ms (88.81%), APPEND/COMMIT intersections 2.797/2.395 ms. Not exclusive causation of the cross-engine gap; endpoints differ.
- **Candidate/verification**：Correlate batches, slot release, future publication and owner consumption before bounded coalescing/pipelining; verify ownership, failures and fairness.
- **Tried/rejection scope**：T1 raises 9.502→9.860 ms; T3 improves mean but worsens P99; T6 does not establish pure lock causation.

### 2. Accepted to business Apply

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 38.230 / 106.513 | 23.980 / 64.071 | +14.250 ms / +59.42% |

- **Cause status/evidence**：Confirmed 9+12, mostly position 9; no independent cause or double-counting.
- **Candidate/verification**：Use same-request joint waits and probe-free E2E; check waiting transfer.
- **Tried/rejection scope**：T3 adds 1.446 ms, rejecting shorter-subsegment implies shorter-whole.

### 3. Business computation

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.083 / 1.429 | 0.077 / 2.047 | +0.006 ms / +8.08% |

- **Cause status/evidence**：UNKNOWN: tiny mean gap about 0.006 ms, lower P99, same SHARED business; no CPU/compilation/pause attribution.
- **Candidate/verification**：Profile equal inputs; preserve balances, receipts, outbox and outcomes.
- **Tried/rejection scope**：T1/T2/T3 do not isolate computation; no specific algorithm ruled out.

### 4. Immutable state installation

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.055 / 1.009 | 0.065 / 1.906 | -0.010 ms / -15.66% |

- **Cause status/evidence**：Observed advantage; causal explanation UNKNOWN. Sharing exists but does not establish the cross-engine cause.
- **Candidate/verification**：Preserve immutable roots/history and require allocation/CPU evidence.
- **Tried/rejection scope**：Historical COPY/SHARED measures copy costs, not this exact gap; no installation option ruled out.

### 5. Applied result to observed completion

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.018 / 11.263 | 0.122 / 3.320 | +1.896 ms / +1553.58% |

- **Cause status/evidence**：UNKNOWN: 2.018 versus 0.122 ms mixes results, futures, callbacks and driver observation; not all network.
- **Candidate/verification**：Split encoding, future completion, callback and observation timing/threads; retain success after Apply.
- **Tried/rejection scope**：T3 barely changes 2.020→2.018 ms; T4 W2 2.750 ms; other future policies remain open.

### 6. Storage setup / queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 1.715 / 9.908 | 0.725 / 4.260 | +0.990 ms / +136.59% |

- **Cause status/evidence**：Known shared I/O queue/setup; batch frequency, preemption/probe shares UNKNOWN, not physical disk service.
- **Candidate/verification**：Correlate task submission/start, depth and batch bytes/entries before bounded executor changes.
- **Tried/rejection scope**：T1 raises 1.642→1.763 ms; T3 1.715 ms; earlier wakeup is not automatically better.

### 7. Leader synchronous log persistence

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 4.274 / 9.502 | 1.416 / 5.058 | +2.857 ms / +201.74% |

- **Cause status/evidence**：Known FileLogStorage log/metadata persistence versus RocksDB; H actual batch 14.91 entries. Individual protocol/batch/syscall/scheduling shares UNKNOWN.
- **Candidate/verification**：Measure per-batch WAL/metadata/directory forces and service; preserve sync semantics and crash recovery.
- **Tried/rejection scope**：T3 improves 4.754→4.274 ms; T1 14.56 entries and 5.602 ms. Disabling sync is untested and non-equivalent.

### 8. First send to first successful ACK

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.849 / 28.171 | 9.446 / 22.535 | +3.403 ms / +36.03% |

- **Cause status/evidence**：Partly known transport, follower queue/persistence, ACK return/consumption; pure RTT and shares UNKNOWN. Same-host data do not prove cross-host disadvantage.
- **Candidate/verification**：Correlate send/receive, follower durable and ACK send/receive/consume with clock-skew treatment across hosts.
- **Tried/rejection scope**：T5 alignment leaves gap; parameter mismatch is not all of it. T4 W2 grows to 15.490 ms.

### 9. Accepted to commit dispatch

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 25.692 / 48.357 | 11.846 / 27.058 | +13.846 ms / +116.89% |

- **Cause status/evidence**：Confirmed partition: 10.226 ms accepted→send, 12.849 ms send→both observed, 2.618 ms both→dispatch. Slot/window constraints remain; last span is not exact future-ready delay.
- **Candidate/verification**：Add COMMIT_ONLY W2; control realized batches before wake/coalescing trials, measure future publication/owner consumption, preserve quorum/durability.
- **Tried/rejection scope**：T3 saves 0.531 ms at end but adds about 0.768 ms earlier; total +0.237 ms. T2 fails whole-span gain; T4 has tail tradeoffs.

### 10. Commit storage queue

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.577 / 2.984 | N/A | N/A |

- **Cause status/evidence**：N/A: separate H commit-I/O queue has no equivalent J marker. Missing is not zero; no cross-engine cause established.
- **Candidate/verification**：Inspect H frequency/queue/coalescing while preserving recovery/failures; compare enclosing paths.
- **Tried/rejection scope**：T3 improves H 0.702→0.577 ms and P99; no J ranking.

### 11. Commit metadata persistence

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.286 / 6.511 | N/A | N/A |

- **Cause status/evidence**：N/A: H explicitly persists/replaces commit metadata and forces directory; no equivalent J marker. Recovery difference known, cost delta UNKNOWN.
- **Candidate/verification**：Measure forces before coalescing/format changes; preserve recovery, monotonicity and success semantics.
- **Tried/rejection scope**：T3 improves 2.437→2.286 ms but worsens P99. Removing persistence/disabling sync untested and non-equivalent.

### 12. Commit dispatch to business Apply

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.537 / 76.518 | 12.134 / 48.810 | +0.404 ms / +3.33% |

- **Cause status/evidence**：Partly known: H includes commit durability and Apply. Its regression mainly follows owner callback (7.519→9.062 ms); queue/prior-business/preemption shares UNKNOWN.
- **Candidate/verification**：Split publication, Apply enqueue/start, reads and prior business; check waiting transfer with shared bounded workers.
- **Tried/rejection scope**：T3 raises 11.328→12.537 ms; T4 W2 13.572 ms; other Apply policies not ruled out.

## 3. Experiment ledger and next steps

| ID | Proposal | Result | Disposition |
|---|---|---|---|
| T1 | Wake only | Empty Mean −2.17%; history +4.08%; batch 17.07→14.56 | No universal win; retain local collection gain |
| T2 | Earlier check only | History Mean +6.25%, P99 +85.61% | Do not promote alone; other policies open |
| T3 | Combined W1 | Empty Mean −1.02%, P99.9 +9.23%; history Mean +1.75% | Broad NOT_MET |
| T4 | Combined W2 | vs COMMIT_BASE Mean −8.65%/−8.10%; vs W1 history P99 +4.92%, P99.9 +22.93% | Retain conditionally; COMMIT_ONLY W2 missing |
| T5 | JRaft alignment | W1/W2, 32 entries, 49152 B | Gap remains; mismatch is not the entire cause |
| T6 | Prior ACK priority / lock factorial | ACK+COMMIT empty Mean +15.82%; unlock with continuation +7.18%/+2.53% | Prior internal controls do not support promotion; workload-dependent |
| T7 | COMMIT_ONLY W2 / bounded coalescing / future-ready probes | NOT RUN | Proposed, not ruled out |

T1–T5 use current-run controls; T6 uses prior-run internal comparisons, never subtracting absolute times across runs. Smaller batches are measured; their delay contribution still needs per-batch force/service evidence.

Priorities: P0 add COMMIT_ONLY W2; P1 correlate batches, force, queues and collection before coalescing; P2 split 5/12. Change one attributable factor; check equal work, rounds, Mean/P99/P99.9 and correctness without weakening durability/quorum/Apply.

## 4. Setup and evidence

SHARED account, inflight 64, 29 B; 4096 probe-free requests (preload 0/4096), 2048 diagnostics, three rounds. Three replicas/driver share one JVM, 2-vCPU hosted, Java 21, 1-GiB heap. Local API excludes separate client RPC. Window/batch limits match, actual batches/encoding/native storage/transport differ; not dedicated capacity.

- [Complete measured report](../2026-11-05-commit-wakeup/final-report.en.md)
- [Prior isolated trials](../2026-11-05-owner-progress/final-report.en.md)
- [Evidence / hashes / tests](../../evidence/2026-11-05-commit-wakeup/README.md)
- [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) · [FileLogStorage](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Report contract](../../../engineering/Performance-Report-Contract.md)

Historical validation: 764 standard tests (4 skips, zero failures/errors), 6 native probes, 87 analysis tests, 153 gates passed; 63 samples/215040 measured requests complete. New build/tests/Benchmark NOT RUN; this task checks correspondence and reports.
