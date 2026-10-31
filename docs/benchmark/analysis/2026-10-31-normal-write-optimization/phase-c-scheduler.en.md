# Phase C: faster first send, scheduling trial rejected

**Decision: revert the scheduling order and its candidate-specific assertion from7ee17c9; retain Phase B cache and native port reservations.** This is a measured rejection, not an accepted optimization. The trial commit and negative control remain reproducible.

[Actions41183719936](https://github.com/smartscity/HyperRaft/actions/runs/41183719936) · [Raw evidence](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/README.md)

Cache baseline9942c13,scheduler7ee17c9,and JRaft share harness7ee17c9 in three B/C/J/J/C/B rounds. One EPYC7763/2vCPU,Java21,ext4,1GiB heap,three replicas per JVM,64inflight,native durability; each sample has separate5s warmup and fresh10s measurement. Absolute values cannot be compared with earlier EPYC9V45 jobs. Formal capacity:NOT_COMPARABLE.

Full archive SHA256,raw manifest,source/binaries,complete request correlation,absence of sampling interference and gate coverage passed independent local revalidation. All tails are retained.

| Variant | Requests | Mean | P50 | P99 | P99.9 | Max |
|---|---:|---:|---:|---:|---:|---:|
| BASELINE | 31664 | 121.210 | 111.941 | 305.367 | 358.196 | 380.091 |
| CANDIDATE | 33089 | 116.298 | 104.095 | 285.672 | 470.888 | 491.436 |
| JRAFT | 47089 | 81.435 | 77.423 | 167.572 | 213.763 | 227.778 |

Milliseconds. Pooled Mean falls4.05% and P99 falls6.45%,but P99.9 rises31.46%. Comparing average sample means within each round gives−11.88%,+1.23%,+0.16%: improvement is not consistent. Mean ranges109.653–131.219 vs99.298–128.062ms overlap substantially; CV5.79% vs9.09%.

[Complete Mean/P50/P99 tables and every sample](phase-c-scheduler-data.en.md)

![Twelve positions](phase-c-scheduler-stages.en.svg)

![Mean waterfall](phase-c-scheduler-waterfall.en.svg)

Rows1,9,12,3,4,5 partition E2E; row2=9+12 and must not be added again. The waterfall decomposes one change, not six independent gains.

| Position | Mean delta ms | Improvement,regression,and next action |
|---|---:|---|
| 1. Submission / admission queue | +1.566 | Admission regresses. Alternation gives a replication read an earlier storage-slot opportunity. This interval also includes encode/offer/owner residence; it is not all park time. Keep bounds and test fixed arrivals. |
| 2. Accepted to business Apply | -6.635 | The parent improves, but stage12 offsets part of stage9. Judge complete requests; never add all three intervals. |
| 3. Business computation | -0.000 | Business computation is unchanged and the mean delta is small. No evidence promotes computation to the first optimization target; compare equal histories. |
| 4. Immutable state installation | +0.047 | Installation is slightly slower and still copies growing receipts/outbox. Completed counts differ, so this is not direct proof of slower identical work. Phase F fixes work/history. |
| 5. Applied result to observed completion | +0.111 | Completion observation regresses; it includes receipt polling, result coding and scheduling. Future completion was not moved earlier; preserve the success boundary. |
| 6. Storage setup / queue | +0.242 | Storage queue time regresses without a pool change. Read-slot and commit frequency change; there is no exclusive scheduler measurement justifying more threads. |
| 7. Leader synchronous log persistence | +0.611 | Request-weighted persistence regresses while Leader append batches grow2.323→3.854. Total Leader forces per request fall. Neither per-batch wall time nor commit count alone explains E2E. |
| 8. First send to first successful ACK | +2.268 | ACK Mean/P99 regress. This covers transport, follower persistence and owner consumption. Replication batches shrink17.070→9.819 and data flights per request increase; this is not network RTT. |
| 9. Accepted to commit dispatch | -17.655 | Strong local improvement: pre-send29.726→9.807ms; lagging-progress/empty-data-window preparation opportunities disappear. Source scheduling mechanism is supported, but local improvement is insufficient for retention. |
| 10. Commit storage queue | +0.014 | Commit queue slightly regresses. More frequent commit/task handling may influence it, but the interval does not prove a unique cause. It overlaps stage12. |
| 11. Commit metadata persistence | +0.078 | Commit operations rise0.0904→0.1981 per request. Temporary-file force,rename,directory force remain. Preserve recovery and do not add this observation to stage12 again. |
| 12. Commit dispatch to business Apply | +11.020 | Wait grows11.020ms. Overlap with existing Apply execution grows62.021→72.289ms while retrieval overlap falls0.381→0.322ms. Earlier commit dispatch itself lengthens this window; it does not prove an individual Apply executes11ms longer or cache-lock contention returned. |

## Mechanism evidence and its limits

`ReplicaAgent.step` alternation lets catch-up reads run before append ingress empties; deterministic candidate/old-source tests prove that behavior. Data-flight occupancy rises34.8%–45.6%→78.7%–81.2%; lagging-progress/empty-window opportunities fall41,672→0. Still,99.85% of candidate preparation opportunities face both lagging progress and a retained flight. This does not prove multi-flight pipelining has no value; it identifies another testable constraint. Do not accumulate protocol complexity on an inconsistent E2E optimization before fixed-history/load controls.

Leader append batches fall13,633→8,585 while commit operations rise2,863→6,555. Normalized total Leader DATA+METADATA+DIRECTORY forces actually fall1.4725→1.1746/request. More commits do not prove more total disk work. Data flights rise0.1172→0.2037/request,which may affect follower work frequency; exclusive device service time is not measured.

All requests are below500ms,but candidate data-force wall spikes reach about347/340ms. Maximum GC pauses are116.35ms baseline,117.55ms candidate,25.04ms JRaft. Force wall time can overlap scheduling/GC and is not pure device time; maxima alone do not prove the unique cause of P99.9. CPU/off-CPU flame graphs:NOT_MEASURED.

Correctness did not fail: local candidate clean build passed725standard tests(two opt-in skips),3explicit native tests and198integration tests. Remote133Runtime,59Storage,5startup and3native tests per side passed; Python69passed. Performance rejection is distinct from a correctness failure.
