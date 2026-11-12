# Run-specific attribution: gains, remaining waits and concrete next changes

Data comes from the complete Actions 43258599799 artifact. Independent fixed-work, diagnostic and physical-counter checks are retained in [publication evidence](publication/qualification.json). Source mechanisms are distinguished from unmeasured shares. Proposed next changes are NOT RUN. Gaps are calculated before rounding, so subtracting displayed values can differ by 0.001 ms.

[Full positions 1–12 report](README.en.md) · [Physical counts, CPU and allocation](physical.en.md)

### Overall: modest gains, with JRaft still ahead

Agent-free default mean falls from 20.077 to 19.379 ms (3.48%), but remains 6.940 ms or 55.79% above JRaft at 12.439 ms. History mean improves from 12.829 to 12.586 ms (1.90%), yet remains 5.133 ms or 68.88% above JRaft. History P99 regresses from 23.637 to 26.712 ms (+13.01%). This is neither a universal win nor a result that has overtaken JRaft. The fixed runs retain production observation counters; they are agent-free, not observation-free.

The diagnostic critical path changes the priority. H position 9 is 6.001 ms slower than J, but position 12 is 5.957 ms faster. Admission-to-business-start is consequently almost equal: 30.664 versus 30.620 ms, a 0.043 ms difference. Of the 26.643 ms diagnostic E2E gap, result delivery contributes 22.763 ms (85.44%) and admission 3.905 ms (14.66%); slightly faster H computation/installation offsets part of the difference. Do not project these diagnostic shares onto the 6.940 ms agent-free gap: diagnostic H/J E2E is 58.777/32.134 ms, versus 19.379/12.439 ms in default fixed work, with different observation profiles and populations.

Default H uses 0.641 versus 0.403 CPU ms/request and allocates 19.343 versus 15.717 heap KiB/request, approximately 59% and 23% more. Both record six collections in default; history records six for H and three for J. Buffer reuse does not eliminate protocol/dispatch work or all heap allocation. These process totals do not establish a per-stage CPU or GC cause, and exclude retained direct/native/mapped memory.

### Active notification still has two batch barriers

![Source dependencies inside position 5](delivery.en.svg)

Only the complete position-5 interval has measured Mean/P99. Red boxes are source-confirmed batch barriers with UNKNOWN individual shares; node sizes do not encode their durations. [Mermaid](delivery.en.mmd)


The current HyperRaft Apply loop executes its batch before publishing individual ready-result notifications. An early item can therefore wait for later business work in its batch. The result stripe then collects and retires a bounded set of receipts, builds delivery callbacks, exits its monitor, and only then executes those callbacks. An already-ready result can wait behind other receipt preparation. See the pinned `ApplyGroup:152`, `WriteResultStripe:145`, and `PendingWrites:80` links above.

JRaft's benchmark adapter completes each encoded result immediately after that item's business Apply. Its synchronous completion chain runs before the next Apply item. Consequently, more preceding work can appear in the next request's position 12, while HyperRaft records batch-tail and delivery-owner waits in position 5. Both adapters produce business results; this is not a missing-result advantage for JRaft.

These mechanisms are source-confirmed. Their individual shares of the steady diagnostic **22.763 ms** gap are not established by these observations. Cold single-write substeps cannot substitute for steady-state substep distributions.

Candidate changes: publish each item's bounded ready notification after its applied index and result state become visible; retire and dispatch results in smaller bounded chunks outside the stripe lock. Preserve shared workers, exactly-once completion, term/lifecycle/deadline checks, and committed-Apply success. Do not move arbitrary client continuations onto the State thread. Evaluate these changes independently.

### Position 1: the mean improved, but admission waiting and tails remain

Admission mean improves from 5.867 to 5.099 ms (13.09%); P99 stays near 44.5 ms and is 44.915 ms in final, versus JRaft 1.194/7.963 ms. Corrected offer-entry-to-common-drain accounts for 4.003 ms, or 78.51% of H admission. Common-drain-to-reservation is 0.688 ms; entering runtime and reaching offer contributes 0.408 ms. The per-request observer lag is only 0.172 ms, so correcting that boundary does not explain the 3.905 ms JRaft gap. The interval includes offer/drain execution and observer/pause costs, not pure queue residence.

H already admits while prior appends persist. Remaining source-level conditions include retained-entry/byte credits, peer/control head barriers and bounded owner opportunities. A mixed ordinary drain can consume an append opportunity even when it only handles a peer message. J batches in its Apply consumer while replication/disk consumers have different execution ownership, and its admission endpoint is earlier, at log-manager entry. Neither difference alone proves the measured gap. Next count why queued appends receive no admission opportunity. Test separate actual-append and peer/control allowances while preserving the four-batch/turn/time bounds and term/snapshot/control ordering; optimize credit collection if that is the actual blocker. Check batch fragmentation and E2E alongside position 1. The retained observations do not quantify each blocker within the 4.003 ms.

### Position 9: pre-send dominates its gap, but not the overall E2E gap

H/J position 9 is 20.713/14.712 ms. Pre-send 9A contributes +5.032 ms (83.85% of the +6.001 ms gap); first-send-to-ACK 9B adds only 0.274 ms, and ACK-to-commit-dispatch 9C adds 0.694 ms. The main observed difference is not the total ACK/network exchange. J first-ACK internal components remain UNKNOWN. H and J both replicate admitted memory logs, so the old local-durable-prefix-before-send explanation is obsolete. H sends before its local durable marker for 1420/6144 requests; the marker follows publication, so this count alone does not prove sending before physical force.

H 9A divides into 2.268 ms before local I/O starts, 1.840 ms overlapping local I/O, and 3.862 ms after its durable marker; J is 0.733/0.853/1.353 ms. These temporal differences close to +5.032 ms but are not exclusive causal disk contributions. Within the post-marker interval, exclusive accounting assigns 2.358 ms to prior-flight-related work, including 0.844 ms before the earlier ACK reaches the leader and 0.840 ms with that ACK queued but unconsumed. Current preparation/publication totals 0.301 ms. Overlapping owner-active time is 3.474 ms, about 90%; all-peer windows are full for 2.362 ms. These overlaps cannot be added. The owner is frequently executing other work, not simply unscheduled. Wall-time observation still includes instrumentation and pauses.

Test a bounded ready-send opportunity after eligible ACKs release a window and before admitting another append batch. Current progressWhileStoring flushes progress, drains an append, then schedules replication. Preserve W1, epoch/control barriers and turn limits; check that admission and other Groups do not regress. S4 also moves outer encoding relative to the unchanged SENT boundary, potentially between 9A and 8.1, with poll racing the caller. Evaluate total 9, 12 and agent-free E2E, not 9A alone.

### Position 10: materially better; part of S5 queue savings moves into execution

Commit-queue mean falls from 2.181 to 0.915 ms (58.04%), and P99 from 18.178 to 4.329 ms. Calling it a regression would contradict this run. S1 brings it to 1.355 ms, consistent with starting an idle COMMIT consumer without waiting for owner batching to finish, but local improvement does not guarantee E2E benefit.

S5 versus S4 reduces position 10 by 0.608 ms while increasing 11 by 0.356 ms. Their per-request combined mean improves only 0.252 ms, from 2.336 to 2.084 ms. Fusion can share an execution interval with APPEND; that mechanism is confirmed, but these totals do not prove it exclusively caused the 0.356 ms increase. S2→S3 additionally reclassifies worker term/local-position checks across COMMIT_IO_BEGIN; combined 10+11 is essentially unchanged at 2.039→2.038 ms. J lacks H's standalone forced commit-index publication step, making 10/11 structural N/A rather than missing zero measurements.

Independently compare commit-target coalescing and append-plus-commit fusion. Correlate actual executing commands, bytes, forces and queue/service durations, not original receipt counts. Examine whether large fused commands explain the history-tail regression before limiting appended bytes or age; retain standalone idle commits, FIFO dependencies and durability. That tail mechanism is a testable hypothesis, not a conclusion established by these observations.

### Position 12 is better than JRaft but still contains reducible handoffs

HyperRaft position 12 falls from **11.638 to 9.951 ms mean**; JRaft is **15.908 ms**. Current mutually exclusive children are **0.915 ms queue**, **1.169 ms execution/publication observation**, **2.901 ms owner boundary before Apply**, and **4.965 ms publication/boundary-to-business handoff**. The last two total **7.866 ms**, approximately **79.05%** of position 12. They are waiting locations, not exclusively OS scheduling time.

An alternative overlap view finds **1.631 ms** of other requests' business compute/install within HyperRaft position 12, versus **6.308 ms** for JRaft. Do not add this alternative view to the four-child partition.

For **566/6144** current HyperRaft requests, Apply begins after the durable marker but before the corresponding owner COMMITTED marker. That late callback is not a prerequisite for those requests. A possible future optimization is a bounded, thread-safe State-ready notification after durable publication, without mutating Raft state from the storage worker or changing completion semantics.

### Cold positions 5.5 and 5.6 expose different costs

For three cold HyperRaft trials, position 5.5 is **3.750/0.588/1.773 ms** and position 5.6 is **5.203/0.845/3.675 ms**. These are three individual observations, not a meaningful tail distribution.

In trial 1, deadline removal takes **1.829 ms wall time**, but approximately **0.062 ms thread CPU**; the other trials take only **0.020/0.112 ms wall time**. The current identity-indexed deadline heap does not scan all receipts, and this single-write case has one item. The evidence does not justify blaming a slow deadline-scan algorithm. The remaining wall-time cause is UNKNOWN; wall-minus-CPU is not automatically GC.

Position 5.5 also contains work after the response-decision marker within `WriteReceipt.outcome`, so it is not pure retirement. Delivery creation takes **0.324/0.222/0.728 ms**. Trial 3 has about **0.193 ms** of same-thread delivery-lambda class loading overlapping that work; the overlap must not be added again.

In trial 1, position 5.6 contains **4.661 ms** of `FixedAccountDriver.lambda$drive$3` self wall time, with **4.190 ms** overlapping first loading of the benchmark's `FixedAccountDriver$Terminal`. The other HyperRaft trials show **0.326/0.883 ms** for that class load. JRaft also loads this class in its result path: approximately **1.283/0.364/1.173 ms**. This is benchmark endpoint initialization, not network or Raft business execution. Separate benchmark/bootstrap initialization from true cold business behavior symmetrically, and retain the original cold control.

The explicit-operation view labels 5.6 UNOBSERVED, but method-self and class-loading views provide partial detail. UNOBSERVED does not mean idle CPU. Method self wall time includes uninstrumented callees and pauses; it is not CPU-instruction-level atomic cost.

### Ordered-stage decisions

- S1: a clear local commit-queue improvement, but pooled means regress in both fixed workloads. Default pooled P99 rises 14.880 ms despite two of three trial directions improving.
- S2: pooled mean/P99 improve in both workloads; history P99 improves in all three runs. Diagnostic 9C falls from 2.594 to 0.866 ms, directly aligned with removing dependence on collecting an old commit receipt. Default P99.9 nevertheless rises 13.274 ms.
- S3: admission improves 5.720→4.482 ms, while append batches increase 629→713 and mean batch size falls 9.768→8.617. Default mean regresses 0.518 ms; history mean improves 0.297 ms in all three trials, but history P99 increases 1.416 ms. This is a throughput/latency/fairness tradeoff, not an unconditional win.
- S4: heap allocation is the clearest repeated benefit: −0.359/−0.455 KiB per request in default/history, lower in all six paired trials. Default mean is nearly unchanged. History pooled improvement is driven by trial 2 (−1.424 ms), while the other two regress +0.255/+0.150 ms. Diagnostic 9A, 8.1 and total 9 actually increase in this run; do not claim a measured pre-send latency win.
- S5: default mean improves 0.746 ms in all three trials and pooled P99 improves 4.442 ms; history mean/P99 regress 0.154/3.217 ms. One history run's +1.078 ms mean offsets two improving runs. Diagnostic append batches increase 648→760, so physical force evidence and batching must accompany the fusion story. The result supports a default-workload benefit and a history regression, not a universal best configuration.

These are successive increments on prior changes, not isolated component ablations. Interactions, different ordering and broad statistical claims remain unestablished. First qualify the complete raw data; then prioritize real production-path admission/result handoffs, followed by ACK-to-ready-send ordering and S5 history-tail controls. Do not remove callback isolation, exactly-once completion, deadlines, term checks or force semantics merely to align latency with JRaft.

### Pinned source and obsolete explanations

The old single-APPEND explanation no longer applies: admitted memory logs can replicate. Term lookup reads an in-memory index, not another disk read. JRaft does return real applied results. H retains leader-local durability eligibility and recoverable commit progress; J forms a majority from replica votes, which can be the two followers, and has no matching independent commit-index force on this path. Removing H’s constraints is outside this optimization.

[H accepted-memory replication](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/AcceptedLeaderLog.java#L82) · [H owner progress](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L177) · [H inbox barriers](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java#L269) · [H term lookup](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java#L313) · [H Apply publication](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java#L152) · [H result dispatch](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java#L145)

[JRaft 1.4.1 BallotBox](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java#L90) · [Follower vote](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java#L1451) · [Leader disk vote](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/NodeImpl.java#L1292)
