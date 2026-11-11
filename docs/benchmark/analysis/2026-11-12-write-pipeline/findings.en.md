# This run: an effective improvement, still behind JRaft

[Complete twelve-position report and children](README.en.md) · [Chinese](findings.zh-CN.md) · [Evidence and reproduction](evidence.md)

## End-to-end outcome first

The three variants share one Actions runner, W1 and a 32-entry batch cap, with three repetitions. Both engines wait for a durable quorum and business Apply, returning actual results. The following population has no deep Java agent.

| Workload | Old H Mean / P99 ms | Current H Mean / P99 ms | JRaft Mean / P99 ms | Current H change |
|---|---:|---:|---:|---|
| Initially empty business history | 27.289 / 76.278 | 20.697 / 64.635 | 12.142 / 29.136 | Mean down 24.2%, P99 down 15.3%; mean still 70.5% above J |
| 4,096 preloaded business operations | 19.355 / 39.594 | 13.287 / 23.385 | 7.373 / 14.987 | Mean down 31.4%, P99 down 40.9%; mean still 80.2% above J |

Default throughput improved **2268.5 → 2883.6 TPS**, versus J **4902.0 TPS**. History throughput improved **3230.2 → 4614.2 TPS**, versus J **7926.6 TPS**. These are short fixed-work measurements, not maximum sustainable capacity. H mean improved in all three repetitions; tails did not improve in every repetition: default trial 3 P99 changed **62.826 → 64.605 ms**.

![Current H and JRaft core resource positions](overview.en.svg)

The chart uses a different, deeply instrumented population. Diagnostic E2E means are H **64.686 ms**, J **31.558 ms**; work sizes also differ, at 2048 versus 4096. **Diagnostic stage milliseconds cannot be assigned as percentages or predicted savings within agent-free E2E.**

## Which positions improved or regressed

These are diagnostic means. Parent and child spans overlap and must not be summed across rows.

| Position | Old H → current H ms | J ms | Supported conclusion |
|---|---:|---:|---|
| 1 Admission | 5.620 → 5.609 | 1.042 | Essentially unchanged mean; queueing remains |
| 6 Log preparation/queue | 2.921 → 2.626 | 0.907 | Improved; a 1.719 ms gap remains |
| 7 Leader log persistence | 4.781 → 2.857 | 1.533 | Clear improvement; separate recovery-metadata work remains |
| 8 First send to ACK | 14.601 → 12.483 | 11.477 | Improved and closer to J; includes transport and follower disk |
| 9 Admission to commit dispatch | 29.747 → 24.222 | 14.424 | Improved; still 9.798 ms above J |
| 10 Commit-record queue | 2.194 → 2.471 | N/A | **Regressed 0.277 ms**; P99 also rose from 11.225 to 14.188 ms |
| 11 Commit-record persistence | 2.643 → 0.963 | N/A | Clear improvement; synchronous commit publication retained |
| 12 Commit dispatch to computation | 12.812 → 10.999 | 15.764 | Current H is faster across this whole span |
| 3 Business computation | 0.070 → 0.081 | 0.106 | Slight H regression, still below J; no independent CPU attribution |
| 4 State installation | 0.048 → 0.049 | 0.084 | Essentially unchanged, below J |
| 5 Result observation | 27.433 → 23.725 | 0.138 | Large diagnostic gap; not proof of 23 ms production delivery delay |

Position 2 contains 9+12: **42.559 → 35.221 ms**, J **30.188 ms**. It is not another independently removable cost.

## Position 1: faster after dequeue, no faster while queued

Current 5.609 ms partitions into driver-to-runtime **0.335**, runtime-to-enqueue **0.101**, queue residence **4.583**, and dequeue-to-index-reservation **0.591 ms**. These sequential spans exclude subsequent persistence and replication.

Queue residence increased **4.433 → 4.583 ms**, while post-dequeue work decreased **0.731 → 0.591 ms**. This combination improved processing after taking a request, not how soon the worker takes it. Residence is **81.7%** of current position 1.

J ends position 1 at log-manager entry; H also completes reservation, so the boundaries differ. H's own before/after boundaries match and establish that residence did not improve. Admission and storage consumption are now decoupled; the explanation that the implementation still requires the previous batch to finish persistence before admitting another is obsolete.

**Target the interval after enqueue while the shared protocol worker has not dequeued the request.** Correlate enqueue, wake, runnable opportunity and drain entry, identifying whether the worker serves this Group, another Group, or is not running. Then change one scheduling policy, such as redundant empty scanning or coalesced notification. Require residence, actual batch sizes, agent-free E2E and cross-Group fairness to improve together. Increasing loop budgets alone can monopolize a worker.

## Position 9: most remaining gap precedes send; post-ACK dispatch regressed

| Sequential child | Old H ms | Current H ms | J ms | Current H − J ms |
|---|---:|---:|---:|---:|
| 9A Admission → first send | 12.874 | 9.181 | 2.880 | +6.301 |
| 9B First send → ACK (position 8) | 14.601 | 12.483 | 11.477 | +1.007 |
| 9C ACK → commit dispatch | 2.272 | 2.558 | 0.068 | +2.489 |

These partition each request's position 9. **9A improved 3.693 ms, 9B improved 2.118 ms; 9C regressed 0.286 ms.** Position 9C may include waiting for local durability as well as owner progress; it is not entirely idle dispatch delay.

A separate intersection view of 9A gives **2.426 ms** before local I/O, **2.398 ms** overlapping local I/O and **4.358 ms** after its durability marker until send. These are temporal positions, not three exclusive causes. H can replicate accepted memory, but W1 and owner scheduling still apply: eligibility for early send does not make the thread execute immediately or release the previous RPC's window.

Within the remaining 4.358 ms, declared-priority accounting assigns **1.055 ms** to the previous ACK not yet reaching the Leader, **0.522 ms** to other replication-pump work, **0.214 ms** to current preparation and **0.234 ms** to current transport publication. The complete window/ACK/owner partition is in the main report. Other resource activity can occur concurrently; labels do not establish unique causation.

J has the same W1 cap but uses 2.880 ms before sending and 0.068 ms after ACK. H's owner consumes ACKs, observes local durability, checks the committable prefix and dispatches commit; J follows its callback/ballot path. **Prioritize prompt bounded progress when ACK and persistence conditions become available, coalescing repeated commit/replication checks. Do not first hide the W1 wait by widening the window.** Preserve local durability limits, current-term checks and failure ownership; watch both 9C and position 10 for regressions.

## Disk work improved; queueing and handoffs still consume time

Source confirms H now forces data and an append-only recovery metadata journal for ordinary appends, and only the journal for ordinary commits. It reuses active channels and reserves file replacement/directory force for checkpoints. J uses synchronous RocksDB WriteBatch and has no equivalent standalone commit-index persistence task here.

First-ACK follower persistence improved **4.955 → 3.194 ms**: directory force **0.463 → 0**, data force **1.230 → 1.205**, metadata force **1.073 → 0.743**, and remaining work **2.189 → 1.246 ms**. This is consistent with removing structural work, but combined changes prevent component-level attribution. Zero directory force applies only to this first-ACK sample population, not all checkpoints or operating conditions.

Current position 12, **10.999 ms**, partitions into commit queue **2.471**, commit durability **0.963**, durability-to-owner-confirmation intersection **3.388**, and confirmation-to-State-computation **4.177 ms**. Faster disk affects only one part. J's 15.764 ms includes preceding-business overlap **6.230 ms** and remaining FSM queue/read/scheduling **9.534 ms**; the latter cannot all be called wakeup delay.

Bounded coalescing of redundant commit progress and faster completion-to-State handoff are candidates, **NOT_RUN** here. They require recovery, failure and fairness validation. Do not remove commit force to turn position 11 into zero, or copy J indiscriminately where H is already faster.

## Position 5 and cold startup are not solved

Diagnostic H position 5, 23.725 ms, exceeds the entire mean of the separate agent-free default population. Different workloads and observer profiles cannot be subtracted directly. This calls for lighter observation, not a claim of 23 ms pure production scheduling delay. J completes a Future through its FSM callback; H includes result-stripe handoff, receipt retirement, decoding and driver observation, with different callback isolation and boundaries.

Three agent-free cold writes: H **47.981 / 44.521 / 52.312 ms**, J **18.135 / 14.698 / 12.949 ms**. The cold gap persists. No same-runner old-H cold control exists; historical report deltas cannot establish a regression caused by this change.

Cold diagnostic 1.1 is **26.927 / 44.008 / 45.878 ms**, with `GroupWrites.accept` self time **19.921 / 32.782 / 32.271 ms**. Self includes unobserved callees, instrumentation and pauses; this is not equivalent CPU time spent in a few lines. Required types were loaded before readiness, but this does not prove all methods, JIT, locks and first-use paths were initialized. Next split `replica.view()`, `apply.view()`, first diagnostic-event use and residual admission work, using complete-call CPU and thread evidence to distinguish execution from pauses. Agent-free cold writes must confirm gains.

Cold 5.5 retirement is **4.001 / 5.061 / 1.897 ms**, and 5.6 callbacks **4.226 / 0.882 / 5.133 ms**. All three method partitions are retained. Position 5.6 includes `AccountCodec.decodeResult`, driver completion and result metrics; it is not receipt cleanup. Operation UNOBSERVED and method self are alternative views of the same time, never additive. Investigate repeated result conversion and metrics/driver work while retaining term-correct Apply success, timeout and uncertain-outcome semantics.

## Next order and rejection limits

1. **Reduce observation interference first.** Keep cheap request timestamps for 1/9/5; use deep instrumentation on small diagnostic samples. Agent-free controls decide actual performance.
2. **Address admission residence and completion-driven progress in 9 independently.** These are the clearest remaining measured locations. Avoid another large combined experiment.
3. **Then address commit queue and State handoff.** Bounded coalescing must preserve recovery, failure, shutdown and cross-Group fairness.
4. **Treat cold first writes separately.** Passing class-preload gates does not solve first-request latency.

Historical wakeup, lock and T1/T3/T6 experiments remain archived; their old-architecture conclusions are not exclusions for this implementation. Larger windows/batches, per-Group workers and weaker persistence were not measured here. The first two need separate matched tests, dedicated Group workers conflict with the shared-worker architecture, and weaker durability is unacceptable.

This run establishes a **beneficial combined change**, not independent benefits from every component or a guarantee of beating JRaft next. Persistence compatibility changed: the new reader accepts legacy storage, but an old binary cannot reopen activated new-format storage. An offline downgrade converter is not implemented.
