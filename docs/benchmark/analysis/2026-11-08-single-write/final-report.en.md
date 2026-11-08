# One business write: complete HyperRaft / JRaft request report

2026-11-08 · [Actions 42456870113](https://github.com/smartscity/HyperRaft/actions/runs/42456870113) · `5cceb5653b446a96eac6b451aebba746727639b5`

**There is no preceding business request.** Every sample starts a fresh JVM, three replicas and files; waits for equal log/commit/Apply positions stable for 500 ms and empty histories/calculation counters; then issues one 29-byte transfer. Each replica adds one entry and performs one calculation. Three trials are three independent fresh clusters, not three queued writes.

This measures the first business write, not warmed low-load latency. Heartbeats remain enabled; class loading/JIT/allocation may affect the first invocation. Replicas share one JVM and host with loopback communication: H uses Aeron and J native TCP. Both use window 1, batch caps 32 entries/49152 bytes, 1 GiB heap and SHARED history; J pipeline/sync/syncMeta are enabled with 4096 Disruptor slots. Actual batches contain one entry. Current production code matches the measured source; report-only files do not change execution.

## Overview: E2E and core positions

| Profile | Trial | H ms | J ms | H−J ms | H/J−1 |
|---|---|---|---|---|---|
| probe-free | 1 | 49.213 | 18.153 | +31.061 | +171.1% |
| probe-free | 2 | 39.235 | 18.094 | +21.141 | +116.8% |
| probe-free | 3 | 43.587 | 20.042 | +23.544 | +117.5% |
| diagnostic | 1 | 59.935 | 32.442 | +27.493 | +84.7% |
| diagnostic | 2 | 68.591 | 36.680 | +31.912 | +87.0% |
| diagnostic | 3 | 80.479 | 38.896 | +41.582 | +106.9% |

**What this experiment resolves.** H is slower in all three probe-free single-write pairs. Therefore the entire gap cannot be explained by a previous business batch. The current request still performs its own work.

Diagnostic trial 1 makes the distinction concrete:

| Potential misreading | Direct observation | Correct interpretation |
|---|---|---|
| All 19.608 ms of admission is queue wait | Offer-entry to drain-exit is 1.994 ms; drain-exit to reservation is 10.812 ms | Investigate current preparation/execution, not a nonexistent previous batch |
| All 8.061 ms of position 6 is storage-worker queueing | Before actual enqueue call 6.681 ms; enqueue call 1.219 ms; after return to I/O 0.161 ms | Most of this span occurs before handing work to the storage queue |
| Position 9 is dominated by post-ACK dispatch | Before send 9.140 ms; replication 8.778 ms; after ACK only 0.153 ms | Prioritize current pre-send preparation for this workload |
| The gap is network slowness | Replication path H 8.778 / J 10.252 ms in trial 1; H is also shorter in trial 2, longer in trial 3 | No universal network disadvantage; the span includes peer storage |
| With no prior request there is no disk cost | Leader persistence H 6.786 / J 1.264 ms; H additionally persists commit position for 1.922 ms | This request's own persistence path remains a confirmed cost |

Admission accounts for 15.712 ms of the 27.493 ms diagnostic trial-1 E2E gap, about 57.1%. **This is not a stable percentage or a decomposition of the probe-free samples.** Position 9 has the largest gap in diagnostic trial 3; all trials are retained.

**Still unresolved.** The 10.812 ms after extraction and 6.681 ms before storage enqueue are located, but their exact method/class-loading/lock/scheduling shares are not proven. H's full business Apply call has 11.536 ms wall time and 3.452 ms thread CPU; the difference is not automatically GC. Relabeling UNKNOWN as queue wait would not establish causation.

**Next concrete order.** Split post-extraction observation/work-item creation, checks in `LeaderAppendFlow.append`, and `LeaderLogReservations.reserve`; also split `prepareAppend` through actual storage enqueue. Record wall/thread-CPU and request-aligned class/lock events before an independent intervention. In parallel, review the log-metadata/commit-position persistence design. Post-ACK dispatch is only 0.069–0.153 ms in these three single writes, so it is not the first target here. Sustained load needs separate acceptance.

P99/P99.9, capacity TPS and optimization gain: **N/A**. Every cell is one actual request. Probe-free samples assess E2E; separate diagnostic samples explain stages. Do not splice them or subtract them as measured probe overhead. Figures use predeclared diagnostic trial 1; the remaining two complete stage sets follow below.

![Overview](overview.en.svg)

![Timeline](timeline.en.svg)

Positions 9 and 12 remain visible: the sequential partition is **1→9→12→3→4→5**, and 2=9+12. Positions 6/7/8 are nested/parallel observations around 9; 10/11 are inside 12. Network-path spans include peer disk work; storage calls include system calls and scheduling. Do not add resource rows or label them pure network/disk/CPU. Exclusive JVM/GC attribution is **UNKNOWN**.

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["1. Admission / memory and scheduling<br/>19.608 ms"]
    H9["9. Accepted to commit dispatch<br/>18.072 ms"]
    H12["12. Commit dispatch to business Apply<br/>5.628 ms"]
    H3["3. Business computation<br/>8.656 ms"]
    H4["4. State installation<br/>1.077 ms"]
    H5["5. Result delivery / observation<br/>6.894 ms"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["1. Admission / memory and scheduling<br/>3.895 ms"]
    J9["9. Accepted to commit dispatch<br/>15.903 ms"]
    J12["12. Commit dispatch to business Apply<br/>3.136 ms"]
    J3["3. Business computation<br/>4.478 ms"]
    J4["4. State installation<br/>2.594 ms"]
    J5["5. Result delivery / observation<br/>2.435 ms"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
```

## Detail: all twelve positions

Tables use diagnostic trial 1, milliseconds; gaps are H−J. N/A is never treated as zero.

### 1. Admission

![Admission](admission.en.svg)

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 19.608 | 3.895 | +15.712 | +403.3% |

**Work being timed.** The caller constructs/encodes the command, offers it to the ingress queue, and the consumer reserves its log index. There is no preceding business batch in this experiment. The table separates caller preparation, offering, queue residence and post-drain reservation.

**JRaft and causal status.** JRaft also uses Disruptor, but its marker stops on entry to LogManager; H stops after index reservation. The gap includes different boundaries, first-invocation costs and handoffs. It cannot all be called queue wait. Removing previous business does not prove that the scheduler explains everything left.

**Next intervention.** Split the largest component into concrete methods; try wakeup/bounded consumption only if residence dominates. Preserve bounds and term checks and require both that span and E2E to improve. Preadmission and autonomous storage consumption already exist. Earlier T1 batch shrinkage does not apply to a one-entry batch, nor does this experiment validate T1 under sustained load.

| H component | ms |
|---|---|
| caller | 4.847 |
| offer | 1.955 |
| queue | 1.994 |
| reserve | 10.812 |

The queue-related interval includes offer/drain operations, not exclusive waiting. First execution and scheduling can affect the other components too.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 2. Accepted to business Apply (9+12)

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 23.700 | 19.039 | +4.660 | +24.5% |

**An enclosing span, not another wait.** Position 2 equals 9 plus 12: obtain commit eligibility, then reach business execution. JRaft also needs replication acknowledgement and an FSM handoff. Attribute the child spans, not this entire parent to disk. Change one child dependency at a time and verify E2E. No performance optimization was applied here; gains/regressions are NOT_EVALUATED.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 3. Business computation

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 8.656 | 4.478 | +4.178 | +93.3% |

**The same account calculation.** Both engines run the same business model. First execution may include class loading, JIT or allocation; this run does not isolate their causal shares. A large value is not GC evidence. Validate the isolated business method before changing initialization or allocation, preserving all calculation semantics. No new candidate was tested or ruled out.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 4. State installation

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 1.077 | 2.594 | -1.517 | -58.5% |

**Installing the new state in memory.** This is neither file persistence nor client completion. Both use SHARED history; execution threads and first-use state differ. A cross-engine difference does not prove a data-structure cause. If material, split construction, installation and allocation while preserving immutable snapshots. No collection/history strategy changed here.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 5. Result delivery

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 6.894 | 2.435 | +4.459 | +183.1% |

**Business has finished but the driver has not observed success.** H polls for committed/applied position and a matching receipt, encodes/decodes the result and completes its Future. J completes from its FSM. This adapter distinction is source-confirmed; the whole span also includes first-result work and scheduling, not just polling sleep. Align receipt visibility, Future completion and observation before trying notifications. Keep success after committed Apply. No delivery replacement was measured.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 6. Log preparation and queue

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 8.061 | 6.162 | +1.899 | +30.8% |

**Preparing this log and handing it to storage.** This span begins at the admission endpoint, so it includes preparation as well as scheduling. It is not entirely a full storage queue. There is no previous business write in that queue. JRaft registers memory logs and hands off to its disk consumer after the earlier LogManager marker. Split before-submit preparation from after-submit waiting before changing wakeup. Autonomous consumption already exists; a new scheduling intervention is NOT RUN.

| Storage handoff detail | ms |
|---|---|
| beforeEnqueue | 6.681 |
| enqueueToIoOrReturn | 1.219 |
| afterEnqueueReturn | 0.161 |

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 7. Leader log persistence

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 6.786 | 1.264 | +5.521 | +436.7% |

**The Leader persists this log.** H appends and forces the log, publishes durable logical-bound metadata through atomic replacement, then forces the directory. JRaft invokes synchronous RocksDB WriteBatch. The table separates H force classes and remaining wall time; the remainder includes file operations, encoding, locks or scheduling, not pure CPU. The source path differs, but J native fsync calls are not separately observed: do not claim exactly one physical sync.

**Candidate.** Design less per-write metadata publication while retaining crash identification of complete, incomplete and truncated logs. A recovery-format or durability-contract change requires design review; deleting force is not acceptable. Verify fault injection plus identical single-write and sustained loads. Earlier lock/wakeup/capacity experiments did not remove this request's own sync cost. New storage design: NOT RUN.

| Leader storage component | H ms | J ms |
|---|---|---|
| FORCE_DATA | 1.603 | UNKNOWN |
| FORCE_DIRECTORY | 0.491 | UNKNOWN |
| FORCE_METADATA | 0.782 | UNKNOWN |
| Remaining wall time | 3.910 | UNKNOWN |
| Full synchronous storage call | 6.786 | 1.264 |

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 8. First send to ACK

![First send to ACK](rpc.en.svg)

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 8.778 | 10.252 | -1.473 | -14.4% |

**Waiting for this request's peer acknowledgement.** This includes transport, follower acceptance, storage queue/persistence, ACK send and Leader consumption. The H ACK is tied to its actual peer; the table shows this RPC's complete lifetime. J has both followers' acceptance/I/O spans but lacks ACK peer identity. The fastest observed follower must not be substituted as the quorum path.

**Candidate.** Follow the largest complete component: disk work calls for persistence investigation, inbox residence for owner consumption. Earlier clipped overlaps with a previous RPC do not establish that ACK handling is the first optimization. Transport, decoding and scheduling are not fully separated; their exclusive shares remain UNKNOWN. New network/ACK strategies: NOT RUN.

| H selected ACK path | ms |
|---|---|
| followerCompletion | 0.068 |
| followerPersistence | 4.143 |
| followerQueue | 0.389 |
| outboundAndReceive | 2.373 |
| returnAndLeaderConsumption | 1.805 |

| H return / consumption detail | ms |
|---|---|
| deliveryToLock | 0.002 |
| enqueue | 0.014 |
| handle | 0.064 |
| inboxWait | 0.787 |
| returnToDelivery | 0.939 |

| Engine / peer | Acceptance → I/O ms | Full I/O ms |
|---|---|---|
| H/node-1 | 0.389 | 4.143 |
| H/node-2 | 0.316 | 3.956 |
| J/127.0.0.1:33129 | 0.961 | 1.527 |
| J/127.0.0.1:44431 | 0.762 | 1.251 |

Each follower I/O value is its own complete call, not an intersection with another request. J follower acceptance begins at LogManager; H at protocol handling, so queue endpoints are not identical.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 9. Accepted to commit dispatch

![Accepted to commit dispatch](commit.en.svg)

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 18.072 | 15.903 | +2.169 | +13.6% |

**Position 8 is inside this span.** Accepted→first send, send→ACK and ACK→commit dispatch sum exactly below. There is no previous business RPC occupying the window. Remaining pre-send latency belongs to current preparation/handoffs. H now supports accepted-memory-prefix replication; inspect timestamps instead of repeating the obsolete claim that every send waits for local durability.

**JRaft.** Accepted logs can feed replication; the replicator processes ACKs and advances quorum/FSM notification. Both do comparable work with different scheduling and persistence dependencies. Rank these three components, then independently test bounded ACK/completion consumption without harming admission. No intervention was run: a change from an older loaded workload is not an optimization gain.

| Position 9 component | H ms | J ms |
|---|---|---|
| ackToDispatch | 0.153 | 0.039 |
| beforeSend | 9.140 | 5.612 |
| replication | 8.778 | 10.252 |

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 10. Commit storage queue

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 0.970 | N/A | N/A | N/A |

**The current commit task waits to start storage.** This is the same business request, not another batch. JRaft has no corresponding independent commit-position storage queue: N/A is not zero and cannot yield a speed ratio. Preserve bounded handoffs and optimize scheduling only if this component matters. Never move blocking persistence onto the protocol thread to hide queue time. No change was tested here.

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 11. Commit position persistence

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 1.922 | N/A | N/A | N/A |

**Commit eligibility is established; H still persists the commit position.** H atomically republishes metadata and forces the directory. JRaft BallotBox notifies FSMCaller after quorum; it has no independent commitIndex-file persistence at this position. N/A does not mean JRaft skips log durability.

**Cause and candidate.** H's extra serial persistence dependency is confirmed by source and trace. It explains this component, not the entire engine gap. Removing or coalescing it requires an explicit recovery/Apply/success contract, crash tests and a design review, not deleting a force call by analogy. Such an intervention is NOT RUN.

| Commit persistence detail | ms |
|---|---|
| FORCE_DATA | 0.000 |
| FORCE_METADATA | 0.843 |
| FORCE_DIRECTORY | 0.330 |
| other | 0.749 |

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

### 12. Commit dispatch to business Apply

![Commit dispatch to business Apply](apply.en.svg)

| H ms | J ms | Gap ms | Relative gap |
|---|---|---|---|
| 5.628 | 3.136 | +2.492 | +79.5% |

**From commit dispatch to actual business execution.** H includes positions 10 and 11, owner pickup of the completion and handoff to the FSM thread. The four components appear below. JRaft queues an FSM commit event and reaches business execution without H's separate commit-file write. There is no earlier business Apply to wait for in this experiment.

**Candidate.** If persistence dominates, address position 11's design. If pickup/handoff dominates, test bounded notification/consumption. Preserve index order, failure ownership and cross-Group fairness. Earlier queue hypotheses are not proof of this experiment's cause. New scheduling strategy: NOT RUN.

| Position 12 component | H ms | J ms |
|---|---|---|
| applyHandoff | 2.553 | N/A / UNKNOWN |
| ownerPickup | 0.183 | N/A / UNKNOWN |
| persistence | 1.922 | N/A / UNKNOWN |
| storageQueue | 0.970 | N/A / UNKNOWN |
| Full dispatch → business | 5.628 | 3.136 |

[Measured values](single-summary.json) · [Source paths and boundaries](source-comparison.md)

## Every diagnostic sample

| Position | H1 | J1 | H2 | J2 | H3 | J3 |
|---|---|---|---|---|---|---|
| 1. Admission | 19.608 | 3.895 | 19.997 | 4.400 | 15.460 | 7.966 |
| 2. Accepted to business Apply (9+12) | 23.700 | 19.039 | 21.362 | 19.511 | 40.420 | 16.972 |
| 3. Business computation | 8.656 | 4.478 | 16.499 | 6.822 | 15.267 | 9.012 |
| 4. State installation | 1.077 | 2.594 | 0.018 | 2.218 | 1.904 | 2.641 |
| 5. Result delivery | 6.894 | 2.435 | 10.715 | 3.728 | 7.426 | 2.305 |
| 6. Log preparation and queue | 8.061 | 6.162 | 7.818 | 5.573 | 16.838 | 3.415 |
| 7. Leader log persistence | 6.786 | 1.264 | 4.303 | 0.634 | 12.684 | 1.408 |
| 8. First send to ACK | 8.778 | 10.252 | 7.327 | 8.672 | 14.210 | 8.639 |
| 9. Accepted to commit dispatch | 18.072 | 15.903 | 14.874 | 13.831 | 32.505 | 13.455 |
| 10. Commit storage queue | 0.970 | N/A | 0.278 | N/A | 0.389 | N/A |
| 11. Commit position persistence | 1.922 | N/A | 3.339 | N/A | 3.805 | N/A |
| 12. Commit dispatch to business Apply | 5.628 | 3.136 | 6.488 | 5.680 | 7.915 | 3.517 |

## Tried, excluded and still unproven

This is diagnosis, with no production performance change. **The successful cohort excludes waiting for a previous business request.** It does not exclude this request’s own I/O, heartbeats, handoffs or first-use costs, and does not rule out prior-batch effects under sustained load. Older reports/experiments remain intact; differences across runners/workloads are not optimization gains.

| Experiment | Status / scope |
|---|---|
| 42456413770 | INCOMPLETE: 6 probe-free + 1 diagnostic samples preserved; final follower task-state capture race. Not pooled. |
| 42456870113 | COMPLETE: 12/12 fresh-JVM single writes; corrected post-result verification; no timed retry inside matrix. |
| Earlier autonomous storage / T1 / T3 / T6 | Historical workload-specific evidence only; not repeated or globally ruled out here. |
| New disk publication / notification / ACK strategy | NOT RUN; no demonstrated performance gain. |

[2026-11-08 previous report](../2026-11-08-send-path/final-report.en.md) · [2026-11-07 previous report](../2026-11-07-replication-breakdown/final-report.en.md)

## Verification and reproduction

[Evidence](../../evidence/2026-11-08-single-write/README.md) · [Report verification](verification.json) · [Experiment design](../../../engineering/Normal-Write-Single-Request-2026-11-08.md).

This Actions run freshly executed 4 Java tests (including both native three-replica cases), 127 Python tests, the build and independent artifact validation. Full production gates are inherited from 42446672268 after checking success, source identity and unchanged production directories; 785 tests were not rerun here. This is a cold single-write experiment, not machine-power-loss, distributed-capacity or soak qualification.

```sh
python3 -B scripts/benchmark/normal_single_write.py validate \
  --output /tmp/extracted/measurement --report /tmp/single-analysis
```
