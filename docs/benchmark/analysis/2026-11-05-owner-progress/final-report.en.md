# Normal writes: admission and commit progress review

[Actions run 41953438472](https://github.com/smartscity/HyperRaft/actions/runs/41953438472)

Measured source / common harness: `2f685ce4f9be82ec5aa80a54524c8143950a923f`.

90 samples: 60 probe-free and 30 diagnostic, three rounds each. Matched SHARED business, work and history; three replicas and driver in one JVM on hosted Ubuntu/Java 21. The driver calls local submission APIs directly; replicas use native transport. A separate client RPC hop is excluded. Not a dedicated capacity baseline. Earlier reports are preserved; denominators use same-run controls.

## Outcome and adoption decision

**Benchmark execution and evidence validation PASS; broad performance acceptance of the combined candidate NOT_MET.** The candidate remains on the test branch for review. Do not promote ACK priority plus commit overlap as a universal improvement or increase the default replication window. No merge, release or deployment occurred.

- Empty history, probe-free: R5 → candidate W1 Mean **19.081 → 22.100 ms (15.82% worse)**; P99 **104.826 → 133.606 ms (27.46% worse)**. JRaft: **8.834 / 29.834 ms**.
- With 4,096 preloaded history entries, probe-free: Mean **16.669 → 13.997 ms (16.03% better)**; P99 **104.420 → 60.868 ms (41.71% better)**; P99.9 **144.632 → 222.722 ms (53.99% worse)**. JRaft: **9.724 / 83.026 ms**. Candidate mean remains 43.95% slower.
- Separate diagnostic samples: stage 9 Mean **36.555 → 30.794 ms (15.76% better)**, P99 16.55% worse; stage 1 Mean **10.341 → 10.657 ms (3.05% worse)**, P99 24.30% worse. Admission remains unresolved.
- Diagnostic mean improves while probe-free empty-history mean regresses. Different request counts and probe costs make these independent populations: diagnostics locate mechanisms and cannot replace probe-free acceptance.

### Stage 1: mailbox residence dominates, leaving little room in shorter locking

Candidate W1 admission averages **10.657 ms**: local driver→runtime **0.033 ms**, runtime→offer **0.055 ms**, mailbox residence **10.137 ms (95.12%)**, and extraction→reservation **0.432 ms**. Runtime→offer includes cloning, monitor acquisition and publication; 0.055 ms is not pure monitor wait.

Admission overlaps APPEND storage slots for **6.045 ms** and COMMIT slots for **2.372 ms**, together **78.99%** of its mean; **2.239 ms** lies outside those slots. Slots include queueing, execution and owner collection, not just disk service. Baseline mailbox residence was **9.804 ms**, increasing to **10.137 ms**.

Source behavior matches this observation: ordinary append still waits for the single storage slot and reserves indices from durable lastIndex. This change permits memory replication and safe ACK observation during commit I/O; it does not pipeline write admission across persistence. Earlier progress in stage 9 therefore need not improve stage 1. Admission endpoints also differ: HyperRaft RESERVED versus JRaft LogManager.appendEntries entry. They are not identical implementation instructions; assess E2E and same-request 1+9+12 together.

Source anchors: [ReplicaAgent.step](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java), [ReplicaStorage.submitCommit](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java), [LeaderReplicationFlow.advanceCommit](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java), [JRaft probe boundaries](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/JraftStageAgent.java).

### Stage 9: less pre-send blocking, no improvement after observed prerequisites

Equal-weight means from three diagnostic rounds of 2,048 requests, in ms. Storage intersections overlap other spans and are not independent additive causes.

| Variant | Pre-send Mean | COMMIT-slot overlap | After observed durability + ACK → dispatch |
|---|---:|---:|---:|
| R5_W1 | 17.683 | 3.497 | 4.427 |
| ACK_ONLY | 15.365 | 2.257 | 3.426 |
| COMMIT_ONLY | 9.493 | 0.870 | 4.712 |
| CANDIDATE_W1 | 13.257 | 1.092 | 4.544 |

Candidate pre-send waiting falls **4.426 ms**; overlap with COMMIT slots falls **3.497 → 1.092 ms**. This supports the intended commit-overlap mechanism. COMMIT_ONLY reaches **0.870 ms**, lower than the combination. Conversely, time from both observed local durability and first successful ACK to commit dispatch changes **4.427 → 4.544 ms**, without improvement. ACK priority has not been shown to eliminate dispatch waiting. That starting boundary is not an exact future-ready or volatile-publication timestamp either.

The remaining stage-9 mean is **2.48× JRaft**. Pre-send waiting is still **13.257 ms**; stage 7 leader persistence is **8.107 ms** versus **2.705 ms**, and stage 8 first send→ACK is **12.993 ms** versus **11.095 ms**. These spans overlap or nest and must not be added. Stage 7 is not pure SSD service; stage 8 is not pure network RTT. The data do not attribute the entire gap to disk or network.

### Splitting phase 5: two effects cannot simply be added

“Phase 5” here means the previous **same-turn continuation plus shorter inbox locking**, not measured position 5 (result delivery). F00/F10/F01/R5 represent source combinations 00/10/01/11 with byte-identical common business and dependency JARs.

| Isolated change | Evidence and decision |
|---|---|
| Continuation with locked dispatch | Empty-history mean regresses in all three rounds, +8.24% pooled. History mean improves 32.36% with mixed round directions. Workload-dependent, not stable. |
| Unlock without continuation | Empty-history mean regresses in all rounds, +64.00%; history mean improves 32.74% with mixed directions. Shorter locks do not establish higher throughput. |
| Unlock with continuation already enabled | Empty/history means regress 7.18%/2.53%, and P99 regress 78.15%/69.45%. This conditional control does not support an adoption claim for unlocking. |
| Phase 5 as a whole | F00→R5: empty 16.446→19.081 ms; history 24.037→16.669 ms. Mean interaction changes from −9.247 to +8.282 ms. Neither additive gains nor a global rollback follows from one workload. |
| New ACK_ONLY | Empty-history Mean/P99 regress. History mean improves in all rounds, −15.56% pooled, but P99.9 regresses 15.54%. Conditional benefit only. |
| New COMMIT_ONLY | Pooled means improve 6.55%/10.85%. Empty-history P99 improves 52.64%; history P99 regresses 11.11%. The most useful isolated starting point for the next experiment, not an established stable winner. |
| New combined W1 | Gains do not combine into a universal improvement. Empty-history mean is worse than COMMIT_ONLY and history tails still regress. Do not directly promote. |
| Windows 2 / 4 | Window 2 improves empty-history mean in every round but severely regresses history round 3. Window 4 also worsens history mean and P99. Keep the default at 1. |

### Next optimization order

1. **Stage 9: use COMMIT_ONLY as the isolated candidate and resolve remaining dispatch waiting.** Add exact storage-task exit, future publication, first owner consumption and commit-dispatch boundaries. Separate batch size, force count/service and queueing. Combine changes only after same-request prerequisite waiting improves and both probe-free workloads avoid Mean/P99/P99.9 regressions.
2. **Stage 1: address admission coupling to the single storage slot.** First evaluate bounded batching/wakeup policy, then review whether separately owned bounded index reservation and persistence completion are needed. Do not bypass busy checks: prove term-change, failure, overload and shutdown behavior without duplicate indices, lost accepted work or early success, and retain hot-group fairness.
3. **Add controls with aligned native settings.** JRaft currently has a configured window of 256 and maxEntriesSize 1024, versus HyperRaft 1/2/4 and appendEntries 32. This is not a strictly matched-window/batch algorithm comparison. Match both controls before assigning the remaining gap to implementation architecture.
4. **Then split position 5 and investigate tails.** Result delivery still trails by about 0.959 ms; separate encoding, future completion, callbacks and driver observation. Window-2 history round 3 has P99.9 859.824 ms with only 8 ms total recorded GC; JRaft history round 3 also reaches 597.219 ms P99.9. Neither direct GC attribution nor removing anomalous rounds is justified. Request-aligned pause, CPU-scheduling and I/O evidence plus a later dedicated runner are needed.

These are next-round proposals. No additional algorithm change or automatic timed rerun followed this result. The current test-branch candidate is not a merge or rollout recommendation.

### Actual settings and comparison scope

| Setting | HyperRaft candidate | JRaft SHARED |
|---|---|---|
| Business and input | SHARED; inflight 64; 29 B payload; 4,096 requests; preload 0 / 4,096 | Same |
| Replica window | Requested 1 / 2 / 4; diagnostic peaks 1 / 2 / 4 in every round | pipeline=true; configured maxReplicatorInflightMsgs=256; actual occupancy not separately measured |
| Batch bounds | appendEntries=32; appendBytes=49,152; batchWait=0 | maxEntriesSize=1024; maxByteCountPerRpc=131,072; applyBatch=32 |
| Durability | WAL force, metadata replacement and directory force; Apply after success | sync=true; syncMeta=true; native RocksDB log |
| Other | Apply stripes/node=2 | Disruptor=1024; enableMetrics=false |

Settings are checked across all six probe-free samples per variant. Identical business/input does not equal identical native storage, transport, queues or observation costs; this experiment does not establish architectural superiority or multi-machine capacity.

### Completion evidence

[Evidence and replay record](../../evidence/2026-11-05-owner-progress/README.md): 90/90 samples, raw manifest, unchanged source/JAR identities and complete request correlation pass. The 80,233,448-byte artifact matches GitHub SHA-256. All five generated files reproduce byte-for-byte locally. This final edition adds editorial attribution, decisions and side-by-side layout; untouched generated originals remain in the artifact.

Remote clean build: 17m04s, 762 standard JUnit tests, zero failures/errors and four skips, including 198 integration and 146 Runtime tests; six additional native probe tests pass. All 153 gates and 85 analysis tests pass. Each of seven runtime controls/candidate roots completes a 128-request compatibility fixture. These fixtures are not claimed as a full regression suite on every control.

The [previous English report](../2026-11-04-five-changes/final-report.en.md), Chinese report, charts and data retain their original hashes. Full statistics and round variability follow.

## End-to-end results (probe-free)

| Cell | Variant | Mean / P99 / P99.9 ms |
|---|---|---:|
| fixed-default | F00 | 16.446 / 55.602 / 82.100 |
| fixed-default | F10 | 17.802 / 58.840 / 110.364 |
| fixed-default | F01 | 26.972 / 148.609 / 176.627 |
| fixed-default | R5_W1 | 19.081 / 104.826 / 187.185 |
| fixed-default | ACK_ONLY | 20.657 / 176.506 / 262.058 |
| fixed-default | COMMIT_ONLY | 17.830 / 49.647 / 119.416 |
| fixed-default | CANDIDATE_W1 | 22.100 / 133.606 / 230.174 |
| fixed-default | CANDIDATE_W2 | 14.852 / 52.594 / 65.893 |
| fixed-default | CANDIDATE_W4 | 15.829 / 50.981 / 144.907 |
| fixed-default | J_SHARED | 8.834 / 29.834 / 106.474 |
| fixed-history | F00 | 24.037 / 213.625 / 217.993 |
| fixed-history | F10 | 16.258 / 61.622 / 137.934 |
| fixed-history | F01 | 16.166 / 144.062 / 157.250 |
| fixed-history | R5_W1 | 16.669 / 104.420 / 144.632 |
| fixed-history | ACK_ONLY | 14.075 / 95.621 / 167.107 |
| fixed-history | COMMIT_ONLY | 14.860 / 116.017 / 169.395 |
| fixed-history | CANDIDATE_W1 | 13.997 / 60.868 / 222.722 |
| fixed-history | CANDIDATE_W2 | 31.246 / 578.786 / 859.823 |
| fixed-history | CANDIDATE_W4 | 14.590 / 106.942 / 132.659 |
| fixed-history | J_SHARED | 9.724 / 83.026 / 597.194 |

## Isolated changes and tail tradeoffs

F00/F10/F01/R5_W1 are continuation/unlock combinations 00/10/01/11. Unlock includes the original out-of-monitor dispatch and payload cloning changes, not just one monitor instruction. ACK_ONLY and COMMIT_ONLY isolate the two new changes. Default window remains 1.

| Cell | Change | Before → after | Mean Δ | P99 Δ | P99.9 Δ | Round Mean Δ |
|---|---|---|---:|---:|---:|---|
| fixed-default | continuation / locked | F00 → F10 | +8.24% | +5.82% | +34.43% | +14.42%, +4.87%, +5.84% |
| fixed-default | continuation / unlocked | F01 → R5_W1 | -29.26% | -29.46% | +5.98% | -50.70%, -29.67%, +19.13% |
| fixed-default | unlock / no continuation | F00 → F01 | +64.00% | +167.27% | +115.14% | +155.88%, +42.25%, +2.08% |
| fixed-default | unlock / continuation | F10 → R5_W1 | +7.18% | +78.15% | +69.61% | +10.26%, -4.60%, +14.91% |
| fixed-default | head ACK | R5_W1 → ACK_ONLY | +8.26% | +68.38% | +40.00% | +14.22%, +15.50%, -2.69% |
| fixed-default | commit overlap | R5_W1 → COMMIT_ONLY | -6.55% | -52.64% | -36.20% | -10.77%, +18.42%, -21.46% |
| fixed-default | combined | R5_W1 → CANDIDATE_W1 | +15.82% | +27.46% | +22.97% | +45.44%, +30.85%, -22.85% |
| fixed-default | window 2 | CANDIDATE_W1 → CANDIDATE_W2 | -32.80% | -60.64% | -71.37% | -49.09%, -23.35%, -16.49% |
| fixed-default | window 4 | CANDIDATE_W1 → CANDIDATE_W4 | -28.38% | -61.84% | -37.04% | -48.70%, -32.11%, +11.78% |
| fixed-default | JRaft | J_SHARED → CANDIDATE_W1 | +150.17% | +347.82% | +116.18% | +205.26%, +144.25%, +94.95% |
| fixed-history | continuation / locked | F00 → F10 | -32.36% | -71.15% | -36.73% | +22.70%, -48.24%, -36.13% |
| fixed-history | continuation / unlocked | F01 → R5_W1 | +3.11% | -27.52% | -8.02% | -12.38%, +5.04%, +13.92% |
| fixed-history | unlock / no continuation | F00 → F01 | -32.74% | -32.56% | -27.86% | +32.82%, -50.55%, -38.39% |
| fixed-history | unlock / continuation | F10 → R5_W1 | +2.53% | +69.45% | +4.86% | -5.15%, +0.35%, +9.88% |
| fixed-history | head ACK | R5_W1 → ACK_ONLY | -15.56% | -8.43% | +15.54% | -14.51%, -26.64%, -7.55% |
| fixed-history | commit overlap | R5_W1 → COMMIT_ONLY | -10.85% | +11.11% | +17.12% | +5.98%, -10.30%, -21.69% |
| fixed-history | combined | R5_W1 → CANDIDATE_W1 | -16.03% | -41.71% | +53.99% | +5.52%, -28.03%, -19.97% |
| fixed-history | window 2 | CANDIDATE_W1 → CANDIDATE_W2 | +123.23% | +850.89% | +286.05% | -7.30%, -11.68%, +324.39% |
| fixed-history | window 4 | CANDIDATE_W1 → CANDIDATE_W4 | +4.23% | +75.69% | -40.44% | -14.99%, +26.46%, +4.28% |
| fixed-history | JRaft | J_SHARED → CANDIDATE_W1 | +43.95% | -26.69% | -62.71% | +54.37%, +111.15%, +12.57% |

Negative means faster. Mixed round directions or worse tails prevent a stable-win claim. Interactions below are differences of mean differences, not sums of percentiles; negative means an additional combined mean reduction.

- fixed-default: phase-5 interaction -9.247 ms.
- fixed-history: phase-5 interaction +8.282 ms.

## Twelve positions: prior baseline, candidate and JRaft

Each cell is Mean / P99 ms from separate diagnostic samples. 2=9+12; 6/7/8 and 10/11 nest or overlap. Do not sum all twelve positions or P99s.

| Position | R5 baseline | Candidate W1 | JRaft SHARED | Candidate−baseline Mean / P99 | Candidate−JRaft Mean / P99 | Interpretation and next step |
|---|---:|---:|---:|---:|---:|---|
| 1. Submission / admission queue | 10.341 / 126.806 | 10.657 / 157.624 | 0.999 / 8.457 | +0.316 / +30.818 | +9.658 / +149.167 | Mean and P99 regress against both baseline and JRaft. Use the four admission boundaries and storage intersections; queue residence is not pure lock wait. |
| 2. Accepted to business Apply | 44.981 / 164.733 | 37.721 / 188.016 | 22.689 / 162.916 | -7.259 / +23.283 | +15.032 / +25.100 | Mean improves but P99 regresses vs baseline; both trail JRaft. Evaluate 9+12 jointly to detect shifted waiting. |
| 3. Business computation | 0.049 / 0.857 | 0.040 / 0.908 | 0.063 / 1.694 | -0.009 / +0.050 | -0.023 / -0.786 | Mean improves and P99 slightly regresses vs baseline; both beat JRaft. Keep business work identical; change only with CPU evidence. |
| 4. Immutable state installation | 0.033 / 0.701 | 0.028 / 0.605 | 0.045 / 1.050 | -0.005 / -0.096 | -0.017 / -0.445 | Mean and P99 improve against both references. Retain SHARED and complete histories; preserve business semantics. |
| 5. Applied result to observed completion | 1.069 / 6.894 | 1.069 / 6.441 | 0.110 / 3.431 | -0.001 / -0.454 | +0.959 / +3.010 | Mean is nearly unchanged and P99 improves vs baseline; both trail JRaft. Separate encoding, callbacks and driver observation; not independently measured here. |
| 6. Storage setup / queue | 1.353 / 16.515 | 1.061 / 4.609 | 2.166 / 77.661 | -0.292 / -11.906 | -1.105 / -73.052 | Mean and P99 improve against both references. Inspect shared I/O queues and batch sizes while preserving bounds. |
| 7. Leader synchronous log persistence | 7.520 / 93.100 | 8.107 / 145.766 | 2.705 / 67.780 | +0.587 / +52.666 | +5.402 / +77.986 | Mean and P99 regress against both references. Compare forces and batches; physical execution is not fully isolated. |
| 8. First send to first successful ACK | 14.445 / 98.775 | 12.993 / 132.640 | 11.095 / 108.701 | -1.452 / +33.866 | +1.898 / +23.939 | Mean improves but P99 regresses vs baseline; both trail JRaft. Includes transport, follower persistence and ACK handling; not pure RTT. |
| 9. Accepted to commit dispatch | 36.555 / 158.256 | 30.794 / 184.444 | 12.422 / 154.499 | -5.761 / +26.188 | +18.373 / +29.945 | Mean improves but P99 regresses vs baseline; both trail JRaft. Compare pre-send waits, commit overlap and windows; accept changes using E2E. |
| 10. Commit storage queue | 0.326 / 1.993 | 0.398 / 2.223 | N/A | +0.073 / +0.230 | N/A | Mean and P99 regress vs baseline; no cross-engine ranking. JRaft lacks an equivalent separate boundary; do not substitute zero or rank. |
| 11. Commit metadata persistence | 3.441 / 70.137 | 2.164 / 7.862 | N/A | -1.277 / -62.275 | N/A | Mean and P99 improve vs baseline; no cross-engine ranking. Preserve durability; coalescing needs separate crash/recovery evidence. |
| 12. Commit dispatch to business Apply | 8.426 / 76.975 | 6.927 / 53.633 | 10.268 / 45.914 | -1.499 / -23.342 | -3.340 / +7.719 | Mean and P99 improve vs baseline; mean beats JRaft but P99 is worse. Check mean and P99 together; includes post-dispatch durability and Apply progress. |

![Stages](stages.en.svg)

```mermaid
flowchart LR
  subgraph H["HyperRaft candidate"]
    direction TB
    H1["1. Submission / admission queue<br/>10.657 / 157.624 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>30.794 / 184.444 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>6.927 / 53.633 ms<br/>Commit durability / Apply scheduling"]
    H3["3. Business computation<br/>0.040 / 0.908 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.028 / 0.605 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>1.069 / 6.441 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>0.999 / 8.457 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>12.422 / 154.499 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>10.268 / 45.914 ms<br/>Prior Apply / scheduling"]
    J3["3. Business computation<br/>0.063 / 1.694 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.045 / 1.050 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.110 / 3.431 ms<br/>Scheduling / memory"]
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
[Rendered side-by-side flow](flow.en.svg)

Each node: Mean / P99. Red nodes mark the next optimization focus, not proven GC or pure-disk attribution. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

HyperRaft stage 12 includes separate commit persistence; JRaft exposes no equivalent standalone disk boundary. A shared row label does not imply identical disk work.

Resource icons show participants, not exclusive causation. GC, JVM pauses and preemption may affect multiple spans; spikes are not attributed to GC without matched pause evidence.

## Same-request joint waiting

| Variant | Diagnostic E2E Mean / P99 / P99.9 | 1+9+12 Mean / P99 / P99.9 |
|---|---:|---:|
| F00 | 61.309 / 263.478 / 372.387 | 60.147 / 261.444 / 371.286 |
| F10 | 61.241 / 250.012 / 263.447 | 60.088 / 246.911 / 262.980 |
| F01 | 61.115 / 271.666 / 430.644 | 60.043 / 269.303 / 429.583 |
| R5_W1 | 56.473 / 196.069 / 217.384 | 55.322 / 195.922 / 215.981 |
| ACK_ONLY | 48.753 / 173.421 / 273.780 | 47.306 / 170.775 / 273.223 |
| COMMIT_ONLY | 47.844 / 213.730 / 223.197 | 46.353 / 213.237 / 222.484 |
| CANDIDATE_W1 | 49.515 / 220.892 / 240.476 | 48.378 / 220.257 / 239.623 |
| CANDIDATE_W2 | 49.480 / 403.786 / 409.675 | 48.330 / 403.272 / 409.440 |
| CANDIDATE_W4 | 41.599 / 206.849 / 312.348 | 40.075 / 206.085 / 310.950 |
| J_SHARED | 23.906 / 165.124 / 177.745 | 23.688 / 165.076 / 177.688 |

## Stages 1, 9 and 12 for every isolated control

| Variant | 1 Mean / P99 ms | 9 Mean / P99 ms | 12 Mean / P99 ms |
|---|---:|---:|---:|
| F00 | 11.784 / 161.178 | 41.243 / 222.989 | 7.120 / 106.699 |
| F10 | 12.353 / 177.392 | 40.261 / 195.711 | 7.474 / 51.283 |
| F01 | 11.767 / 179.958 | 39.913 / 225.623 | 8.364 / 55.545 |
| R5_W1 | 10.341 / 126.806 | 36.555 / 158.256 | 8.426 / 76.975 |
| ACK_ONLY | 8.075 / 80.250 | 31.929 / 136.017 | 7.301 / 44.208 |
| COMMIT_ONLY | 10.249 / 170.151 | 27.496 / 197.224 | 8.609 / 51.140 |
| CANDIDATE_W1 | 10.657 / 157.624 | 30.794 / 184.444 | 6.927 / 53.633 |
| CANDIDATE_W2 | 12.903 / 170.024 | 27.920 / 386.605 | 7.507 / 43.590 |
| CANDIDATE_W4 | 11.112 / 143.480 | 20.040 / 139.027 | 8.923 / 51.753 |
| J_SHARED | 0.999 / 8.457 | 12.422 / 154.499 | 10.268 / 45.914 |

## Complete four-part admission decomposition

Each cell is Mean / P99 ms. Server→offer includes cloning, monitor acquisition and admission work. Residence includes batching, storage barriers and scheduling; neither is pure lock or CPU time.

| Variant / round | Driver→runtime (local) | Runtime→offer | Mailbox residence | Extracted→reserved |
|---|---:|---:|---:|---:|
| F00/1 | 0.037 / 0.772 | 0.114 / 2.658 | 11.031 / 181.850 | 0.418 / 3.002 |
| F10/1 | 0.020 / 0.375 | 0.062 / 1.413 | 15.477 / 138.814 | 0.233 / 1.995 |
| F01/1 | 0.043 / 0.864 | 0.078 / 1.094 | 7.973 / 76.885 | 0.441 / 3.696 |
| R5_W1/1 | 0.025 / 0.515 | 0.037 / 0.585 | 7.017 / 99.709 | 0.370 / 2.234 |
| ACK_ONLY/1 | 0.036 / 0.610 | 0.059 / 1.152 | 9.323 / 112.476 | 0.364 / 3.217 |
| COMMIT_ONLY/1 | 0.068 / 1.160 | 0.093 / 1.741 | 6.719 / 31.701 | 0.572 / 4.187 |
| CANDIDATE_W1/1 | 0.035 / 0.726 | 0.054 / 0.931 | 7.458 / 72.639 | 0.326 / 2.587 |
| CANDIDATE_W2/1 | 0.046 / 0.954 | 0.071 / 1.211 | 9.979 / 70.035 | 0.454 / 3.610 |
| CANDIDATE_W4/1 | 0.045 / 0.839 | 0.079 / 1.592 | 11.334 / 105.695 | 0.634 / 3.700 |
| CANDIDATE_W4/2 | 0.051 / 0.823 | 0.091 / 1.895 | 7.657 / 40.643 | 0.522 / 3.060 |
| CANDIDATE_W2/2 | 0.028 / 0.633 | 0.036 / 0.645 | 9.103 / 81.299 | 0.329 / 2.706 |
| CANDIDATE_W1/2 | 0.037 / 0.870 | 0.058 / 1.334 | 6.614 / 51.606 | 0.470 / 3.708 |
| COMMIT_ONLY/2 | 0.046 / 0.920 | 0.072 / 1.436 | 5.549 / 34.246 | 0.392 / 3.690 |
| ACK_ONLY/2 | 0.053 / 0.973 | 0.072 / 1.343 | 5.878 / 27.173 | 0.531 / 4.070 |
| R5_W1/2 | 0.030 / 0.628 | 0.061 / 1.062 | 9.264 / 97.725 | 0.420 / 4.331 |
| F01/2 | 0.022 / 0.407 | 0.035 / 0.695 | 17.679 / 206.574 | 0.405 / 6.162 |
| F10/2 | 0.044 / 0.858 | 0.133 / 3.348 | 8.010 / 125.340 | 0.572 / 3.807 |
| F00/2 | 0.022 / 0.468 | 0.052 / 1.210 | 14.206 / 189.363 | 0.268 / 1.988 |
| COMMIT_ONLY/3 | 0.048 / 1.084 | 0.057 / 1.024 | 16.538 / 189.331 | 0.593 / 3.621 |
| CANDIDATE_W1/3 | 0.027 / 0.634 | 0.053 / 1.102 | 16.339 / 207.191 | 0.501 / 3.698 |
| CANDIDATE_W2/3 | 0.031 / 0.767 | 0.041 / 0.792 | 18.217 / 174.601 | 0.374 / 2.201 |
| CANDIDATE_W4/3 | 0.031 / 0.659 | 0.040 / 0.734 | 12.452 / 183.811 | 0.401 / 2.885 |
| F00/3 | 0.033 / 0.735 | 0.099 / 1.909 | 8.641 / 142.893 | 0.431 / 5.093 |
| F10/3 | 0.023 / 0.535 | 0.087 / 1.838 | 11.950 / 186.575 | 0.450 / 3.267 |
| F01/3 | 0.045 / 0.764 | 0.076 / 1.358 | 7.984 / 122.633 | 0.521 / 3.499 |
| R5_W1/3 | 0.059 / 0.819 | 0.090 / 1.335 | 13.132 / 152.187 | 0.520 / 4.056 |
| ACK_ONLY/3 | 0.052 / 1.045 | 0.087 / 1.876 | 7.168 / 61.993 | 0.602 / 4.350 |

## Stage 9: pre-send wait and storage intersections

Intersections are not exclusive causes. Owner-return intervals start at observed durability and still include task tail and future publication; they are not exact ready-but-unscheduled time.

| Variant / round | Pre-send Mean | APPEND / COMMIT / READ overlap | Admission storage overlap | Admission outside slots | Peak flights | Deferred ACK |
|---|---:|---:|---:|---:|---:|---:|
| F00/1 | 17.989 | 12.135 / 2.673 / 0.000 | 9.984 | 1.616 | 1 | 0 |
| F10/1 | 30.325 | 20.855 / 5.352 / 0.000 | 14.713 | 1.079 | 1 | 0 |
| F01/1 | 12.884 | 7.436 / 2.212 / 0.000 | 5.665 | 2.870 | 1 | 0 |
| R5_W1/1 | 12.895 | 8.355 / 2.070 / 0.000 | 5.624 | 1.825 | 1 | 0 |
| ACK_ONLY/1 | 18.656 | 13.300 / 2.696 / 0.000 | 8.094 | 1.689 | 1 | 0 |
| COMMIT_ONLY/1 | 9.741 | 6.785 / 0.832 / 0.000 | 4.959 | 2.493 | 1 | 0 |
| CANDIDATE_W1/1 | 11.883 | 9.177 / 1.144 / 0.000 | 6.144 | 1.728 | 1 | 0 |
| CANDIDATE_W2/1 | 2.293 | 1.454 / 0.116 / 0.000 | 8.579 | 1.971 | 2 | 6 |
| CANDIDATE_W4/1 | 1.830 | 0.855 / 0.000 / 0.000 | 9.346 | 2.745 | 4 | 4 |
| CANDIDATE_W4/2 | 1.435 | 0.534 / 0.000 / 0.000 | 5.260 | 3.061 | 4 | 1 |
| CANDIDATE_W2/2 | 1.534 | 0.942 / 0.040 / 0.000 | 7.659 | 1.837 | 2 | 1 |
| CANDIDATE_W1/2 | 10.255 | 7.093 / 1.189 / 0.000 | 4.981 | 2.198 | 1 | 0 |
| COMMIT_ONLY/2 | 7.442 | 5.316 / 0.805 / 0.000 | 4.382 | 1.677 | 1 | 0 |
| ACK_ONLY/2 | 13.191 | 7.614 / 2.195 / 0.000 | 4.388 | 2.146 | 1 | 0 |
| R5_W1/2 | 17.552 | 9.819 / 4.569 / 0.000 | 7.495 | 2.280 | 1 | 0 |
| F01/2 | 26.997 | 21.921 / 1.995 / 0.000 | 15.973 | 2.167 | 1 | 0 |
| F10/2 | 13.820 | 9.455 / 1.925 / 0.000 | 6.758 | 2.000 | 1 | 0 |
| F00/2 | 21.972 | 16.492 / 3.187 / 0.000 | 13.604 | 0.944 | 1 | 2 |
| COMMIT_ONLY/3 | 11.296 | 8.228 / 0.972 / 0.000 | 14.688 | 2.547 | 1 | 2 |
| CANDIDATE_W1/3 | 17.632 | 15.180 / 0.941 / 0.000 | 14.128 | 2.792 | 1 | 0 |
| CANDIDATE_W2/3 | 2.016 | 1.057 / 0.046 / 0.000 | 16.473 | 2.192 | 2 | 9 |
| CANDIDATE_W4/3 | 1.166 | 0.481 / 0.000 / 0.000 | 11.092 | 1.832 | 4 | 4 |
| F00/3 | 17.838 | 9.838 / 4.517 / 0.000 | 7.304 | 1.900 | 1 | 0 |
| F10/3 | 14.515 | 8.508 / 3.294 / 0.000 | 10.600 | 1.909 | 1 | 0 |
| F01/3 | 13.791 | 7.167 / 3.276 / 0.000 | 5.897 | 2.728 | 1 | 0 |
| R5_W1/3 | 22.601 | 15.104 / 3.852 / 0.000 | 11.320 | 2.480 | 1 | 0 |
| ACK_ONLY/3 | 14.248 | 8.625 / 1.881 / 0.000 | 5.316 | 2.594 | 1 | 1 |

## Resources and evidence boundaries

| Cell / variant / round | TPS | CPU ms/success | Java allocation KiB/success | GC ms | RSS KiB |
|---|---:|---:|---:|---:|---:|
| fixed-default/F00/1 | 4003.6 | 0.471 | 16.944 | 40 | 384248.0 |
| fixed-default/F10/1 | 3429.8 | 0.547 | 17.425 | 41 | 393380.0 |
| fixed-default/F01/1 | 1586.4 | 0.820 | 18.045 | 35 | 398352.0 |
| fixed-default/R5_W1/1 | 3164.9 | 0.571 | 17.401 | 30 | 395264.0 |
| fixed-default/ACK_ONLY/1 | 2805.8 | 0.586 | 17.373 | 35 | 381280.0 |
| fixed-default/COMMIT_ONLY/1 | 3585.1 | 0.518 | 17.477 | 36 | 391108.0 |
| fixed-default/CANDIDATE_W1/1 | 2194.6 | 0.669 | 17.872 | 40 | 386696.0 |
| fixed-default/CANDIDATE_W2/1 | 4291.4 | 0.439 | 17.214 | 49 | 391884.0 |
| fixed-default/CANDIDATE_W4/1 | 4234.3 | 0.444 | 17.281 | 39 | 387240.0 |
| fixed-default/J_SHARED/1 | 6377.2 | 0.286 | 15.830 | 18 | 360492.0 |
| fixed-default/J_SHARED/2 | 6883.1 | 0.283 | 15.892 | 17 | 347656.0 |
| fixed-default/CANDIDATE_W4/2 | 4390.8 | 0.430 | 17.239 | 33 | 391084.0 |
| fixed-default/CANDIDATE_W2/2 | 3870.9 | 0.496 | 17.597 | 35 | 395856.0 |
| fixed-default/CANDIDATE_W1/2 | 2998.6 | 0.586 | 17.706 | 54 | 398624.0 |
| fixed-default/COMMIT_ONLY/2 | 3305.8 | 0.559 | 17.484 | 40 | 397912.0 |
| fixed-default/ACK_ONLY/2 | 3373.3 | 0.542 | 17.477 | 38 | 386916.0 |
| fixed-default/R5_W1/2 | 3904.4 | 0.481 | 17.328 | 40 | 390764.0 |
| fixed-default/F01/2 | 2746.3 | 0.593 | 17.127 | 43 | 385492.0 |
| fixed-default/F10/2 | 3714.3 | 0.513 | 17.263 | 37 | 389688.0 |
| fixed-default/F00/2 | 3896.7 | 0.486 | 17.406 | 48 | 391860.0 |
| fixed-default/COMMIT_ONLY/3 | 3727.3 | 0.510 | 17.669 | 32 | 391108.0 |
| fixed-default/CANDIDATE_W1/3 | 3813.1 | 0.496 | 17.722 | 38 | 390400.0 |
| fixed-default/CANDIDATE_W2/3 | 4515.4 | 0.420 | 17.216 | 36 | 392504.0 |
| fixed-default/CANDIDATE_W4/3 | 3350.1 | 0.559 | 17.567 | 35 | 393284.0 |
| fixed-default/J_SHARED/3 | 6957.9 | 0.281 | 15.739 | 19 | 349384.0 |
| fixed-default/F00/3 | 3566.1 | 0.530 | 17.437 | 44 | 396888.0 |
| fixed-default/F10/3 | 3358.7 | 0.549 | 17.259 | 38 | 391004.0 |
| fixed-default/F01/3 | 3517.5 | 0.527 | 17.268 | 38 | 393408.0 |
| fixed-default/R5_W1/3 | 2949.2 | 0.618 | 17.598 | 40 | 391632.0 |
| fixed-default/ACK_ONLY/3 | 3035.7 | 0.588 | 17.408 | 38 | 387184.0 |
| fixed-history/F00/1 | 5683.5 | 0.320 | 16.218 | 5 | 404344.0 |
| fixed-history/F10/1 | 4630.6 | 0.396 | 16.381 | 8 | 406892.0 |
| fixed-history/F01/1 | 4291.8 | 0.396 | 16.787 | 5 | 400732.0 |
| fixed-history/R5_W1/1 | 4892.6 | 0.359 | 16.818 | 10 | 398616.0 |
| fixed-history/ACK_ONLY/1 | 5732.7 | 0.308 | 16.463 | 4 | 402692.0 |
| fixed-history/COMMIT_ONLY/1 | 4591.1 | 0.386 | 17.563 | 9 | 398572.0 |
| fixed-history/CANDIDATE_W1/1 | 4651.4 | 0.383 | 17.057 | 11 | 397664.0 |
| fixed-history/CANDIDATE_W2/1 | 5035.4 | 0.325 | 15.730 | 5 | 398452.0 |
| fixed-history/CANDIDATE_W4/1 | 5445.9 | 0.339 | 16.917 | 8 | 398056.0 |
| fixed-history/J_SHARED/1 | 6932.7 | 0.249 | 15.939 | 7 | 369396.0 |
| fixed-history/J_SHARED/2 | 10690.4 | 0.183 | 15.710 | 9 | 367448.0 |
| fixed-history/CANDIDATE_W4/2 | 4268.5 | 0.400 | 16.573 | 5 | 401500.0 |
| fixed-history/CANDIDATE_W2/2 | 6096.1 | 0.300 | 16.725 | 5 | 399592.0 |
| fixed-history/CANDIDATE_W1/2 | 5374.3 | 0.347 | 17.425 | 5 | 398240.0 |
| fixed-history/COMMIT_ONLY/2 | 4316.4 | 0.417 | 17.405 | 8 | 400920.0 |
| fixed-history/ACK_ONLY/2 | 5282.6 | 0.352 | 17.317 | 4 | 395652.0 |
| fixed-history/R5_W1/2 | 3879.2 | 0.398 | 16.985 | 6 | 401472.0 |
| fixed-history/F01/2 | 4085.9 | 0.413 | 17.087 | 6 | 401708.0 |
| fixed-history/F10/2 | 3875.3 | 0.454 | 16.697 | 4 | 404092.0 |
| fixed-history/F00/2 | 2031.0 | 0.530 | 17.083 | 4 | 400360.0 |
| fixed-history/COMMIT_ONLY/3 | 3885.6 | 0.442 | 17.233 | 5 | 399660.0 |
| fixed-history/CANDIDATE_W1/3 | 3797.0 | 0.442 | 16.776 | 5 | 402124.0 |
| fixed-history/CANDIDATE_W2/3 | 902.1 | 0.833 | 19.471 | 8 | 404748.0 |
| fixed-history/CANDIDATE_W4/3 | 3655.7 | 0.422 | 16.691 | 4 | 397928.0 |
| fixed-history/J_SHARED/3 | 4203.9 | 0.312 | 15.692 | 8 | 371348.0 |
| fixed-history/F00/3 | 2144.5 | 0.476 | 16.745 | 4 | 393816.0 |
| fixed-history/F10/3 | 3332.4 | 0.518 | 16.735 | 6 | 402496.0 |
| fixed-history/F01/3 | 3464.1 | 0.391 | 16.572 | 6 | 402364.0 |
| fixed-history/R5_W1/3 | 3041.4 | 0.532 | 16.653 | 5 | 405588.0 |
| fixed-history/ACK_ONLY/3 | 3290.3 | 0.403 | 16.388 | 4 | 400964.0 |

The Actions artifact retains requests, JFR, environment and source/JAR digests. Each substituted control source records its upstream commit and SHA-256; derived local commits are not upstream revisions. Native transport, storage and metric configurations still differ between engines; same-JVM evidence does not prove multi-machine capacity.
