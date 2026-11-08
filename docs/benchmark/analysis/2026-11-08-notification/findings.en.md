# Result notification: observed gains, costs and next steps

**Measured after active notification: H probe-free E2E 53.033 → 41.538 ms (-11.495 ms / -21.67%); diagnostic position 5 5.649 → 7.270 ms (+1.621 ms / +28.70%).** N J probe-free E2E is 12.944 ms; H remains 28.594 ms higher, or 3.21 times J.

These are means of three independent cold first writes, not steady-state throughput or P99 evidence. The JRaft algorithm is identical in P and N, yet its E2E changes from 13.157 → 12.944 ms; run-to-run variation exists, so not every H stage change is a notification effect.

H does not improve in all three probe-free trials: trial 1 is 35.367 → 52.980 ms, followed by 56.729 → 31.536 and 67.002 → 40.099 ms. The mean decreases; consistently faster completion is not established.

**Why does probe-free E2E improve while diagnostic positions 1/5 regress?** These are requests in different JVMs, and the added receipt/notification methods expand diagnostic coverage. H diagnostic E2E itself is 35.769 → 54.845 ms, opposite to the probe-free direction. The 11.495 ms probe-free reduction cannot be assigned precisely to a stage or exclusively to polling removal. Diagnostic localization does not decompose a different probe-free request.

## 1. What the implementation actually removes

P repeatedly inspected commitIndex/appliedIndex before retrieving the receipt. N encodes the result, publishes appliedIndex and signals the result worker, which validates the original term, deadline and persistence outcome before delivering the business response. Production RPC and Benchmark share this path. Append failure, term changes, Apply failure and shutdown also signal waiters; the nearest deadline wakes timeout handling without scanning commit progress.

Removing polling is not free: Benchmark now registers a real production receipt, adding ingress work. H also retains a result-worker handoff so caller continuations cannot block State. The J adapter normally completes its business Future inline on the FSM callback chain, before native appliedIndex publication. This is an adapter delivery-boundary difference, not an omitted J result.

![delivery](flow.delivery.en.svg)

## 2. Where position 5 now spends time

| N H child | Three-trial mean ms | Minimum–maximum ms |
|---|---:|---:|
| 5.1 Result encoding and Apply return | 0.778 | 0.499–1.178 |
| 5.2 Progress publication before notice | 0.167 | 0.114–0.225 |
| 5.3 Notify, wake and hand off to result worker | 0.242 | 0.139–0.367 |
| 5.4 Consume notice and validate success | 0.043 | 0.037–0.046 |
| 5.5 Take bytes, release receipt and begin dispatch | 3.600 | 1.665–6.624 |
| 5.6 Deliver, decode and complete caller Future | 2.439 | 1.350–3.965 |
| Sum (exactly position 5) | 7.270 | — |

J position 5 averages 2.668 ms, including post-install return, encoding, callback and decoding; H is 4.602 ms higher. J lacks one-to-one probe boundaries for H’s six children; its work must not be represented as six zeros.

5.3 includes producer notification and worker handoff. Finer wakeup/scheduling evidence is needed to separate notification execution from runnable-but-not-running delay. Method self wall includes potential loading, preemption and instrumentation; it is not pure CPU. Position-5 child figures show calls and aligned class loads; uncovered time remains UNKNOWN.

**Post-notice cleanup and delivery dominate this measurement.** 5.5 + 5.6 average 6.039 ms, 83.1% of position 5; notification/handoff 5.3 is 3.3%. Prioritize receipt cleanup and delivery. Wakeup tuning alone cannot address the largest measured block.

| Trial | 1.1 ingress ms | Overlapping notification class load ms | finish wall / CPU ms | Overlapping status-dispatch class load ms |
|---:|---:|---:|---:|---:|
| 1 | 19.606 | 9.271 | 1.521 / 0.887 | 0.289 |
| 2 | 10.653 | 5.238 | 5.721 / 1.074 | 3.053 |
| 3 | 18.989 | 8.151 | 2.333 / 0.961 | 0.492 |

**Why measured admission grows:** the new Benchmark first enters production receipt/notification construction. 1.1 averages 16.416 ms, and all three samples record ApplyResultNotification loading during the request. This locates part of ingress work; class-load wall may include diagnostic transformation and scheduling, so it is not a pure production saving estimate.

**Why delivery remains slow:** most of 5.5 is located inside PendingWrites.finish: deadline removal, receipt closure, credit return, metrics and delivery-task creation. In trial 2 it takes 5.721 ms wall but 1.074 ms thread CPU; the remaining wall cause is UNKNOWN, not established lock contention or GC. All three 5.6 samples encounter first loading of status-dispatch helper WriteCompletionTracker$1, overlapping 3.053 ms in trial 2. This work occurs after business Apply has finished.

**Next order:** (1) time the five finish responsibilities separately, retaining complete-call CPU; (2) initialize required notification/status-dispatch types within their owning startup lifecycles, prove there are no business warmup writes, and retain probe-free controls; (3) reduce redundant construction or metric work only where the split supports it. The observed WriteApplication.bytes retrieval/copy call takes only about 0.003–0.004 ms in each 5.5 sample and does not dominate this interval; copies at other boundaries are not ruled out. 5.3 is also lower priority. These next changes are NOT RUN, not measured savings.

## 3. Which positions decrease or increase

Only non-overlapping main-path positions are listed, using diagnostic measurements. They do not decompose E2E from a separate probe-free JVM.

| Position | H P ms | H N ms | H N − P ms | J N ms | H N − J N ms |
|---|---:|---:|---:|---:|---:|
| 1. Admission | 4.814 | 20.636 | +15.821 | 4.098 | +16.537 |
| 9. Accepted to commit dispatch | 13.752 | 18.402 | +4.650 | 11.403 | +6.998 |
| 12. Commit dispatch to business Apply | 5.903 | 5.534 | -0.370 | 1.319 | +4.215 |
| 3. Computation | 2.240 | 0.251 | -1.989 | 1.434 | -1.183 |
| 4. Installation | 3.411 | 2.753 | -0.657 | 2.209 | +0.544 |
| 5. Result delivery | 5.649 | 7.270 | +1.621 | 2.668 | +4.602 |

This change directly alters work in positions 1 and 5. Replication, commit-file persistence and pre-Apply scheduling in 9/12 are unchanged; numerical movement is not proof of an algorithmic gain.

## 4. Established and unresolved

Verified: real business results, commit/Apply success boundaries, original-term validation, publication before subscription, append/Apply failures, timeout, shutdown, credit return and callback isolation. Held encoding proves full-window rejection; a blocked caller continuation proves State still advances Apply.

Unresolved: cold loading/scheduling variation, extra diagnostic-probe overhead, and J/H ingress/appliedIndex publication differences. Not tried: user continuations on State, early success, dropping commit persistence or unbounded inflight. None is an established explanation or validated optimization.

- [Twelve positions and complete child diagrams](README.en.md)
- [Verification](verification.md) / [Source boundaries](source-map.md) / [Focused call evidence](focus-evidence.json)
