# Normal write: receipt retirement, result dispatch and startup initialization

## Overview: E2E and core resource positions

[Original measurement 42499864129](https://github.com/smartscity/HyperRaft/actions/runs/42499864129) · P `8b4309fdc69fccb1552059bf1d01b37f46f320e7` · D `b0ea80735f33c2b63084c2192535d4e12062cce5` · S `951fedbf1fc44506e6f0c38d25b5045183e83ac4`.

Report date: 2026-11-09 (Asia/Singapore); the directory retains the task start date.

[Corrected qualification PASS 42502363093](https://github.com/smartscity/HyperRaft/actions/runs/42502363093)

The original full build and all 36 requests completed; the old reducer rejected a missing JDK class-load event (the type may load before recording). The corrected workflow reprocesses the same artifact without timed retries or sample replacement.

P = previous notification revision rerun here; D = finer observation only; S = identical observation plus startup initialization. Historical reports are unchanged. Current code below means measured S; verification records production/build/harness identity at the final report commit.

| Three-trial mean | P ms | D ms | S ms | S − D | S − P |
|---|---:|---:|---:|---:|---:|
| H probe-free E2E | 26.957 | 30.002 | 26.093 | -3.909 ms / -13.03% | -0.863 ms / -3.20% |
| J probe-free E2E | 12.046 | 15.254 | 12.710 | -2.544 ms / -16.68% | +0.664 ms / +5.51% |
| H 1 | 19.788 | 23.298 | 16.199 | -7.099 ms / -30.47% | -3.589 ms / -18.14% |
| H 5 | 7.374 | 14.058 | 7.673 | -6.385 ms / -45.42% | +0.299 ms / +4.06% |
| J 5 | 1.874 | 4.155 | 2.812 | -1.343 ms / -32.32% | +0.938 ms / +50.05% |

These are 36 independent-JVM first writes: 3 revisions × 2 engines × diagnostic/probe-free × 3 trials. One business write per JVM means no preceding business backlog; no business warmup or optional preload. P99/P99.9, capacity and formal SLA are N/A.

JRaft production algorithms are unchanged. D/S J controls expose cold-start and runner variation; P/D have different probe coverage. Differences between independent JVMs are not exact observer overhead.

**Two separate checks matter:** whether the named types initialize before ready, and whether probe-free E2E improves. A smaller diagnostic child alone does not establish E2E improvement; three samples do not establish stable tails.

**JVM spikes located:** D trial 1 result delivery contains a 14.141 ms GC pause; P trial 1 installation contains a 22.064 ms GC pause. These are already inside their stages, not extra costs. Their absence in S cannot all be credited to initialization. See [pause evidence](jvm-pauses.en.md).

![comparison](comparison.en.svg)

![resources](S-startup/overview.en.svg)

![legend](S-startup/legend.en.svg)

![timeline](S-startup/timeline.en.svg)

Network = the mixed send-to-ACK path including follower persistence. Disk = persistence call wall time, not exclusive device service. Memory/thread/CPU icons describe work; JVM stalls and unobserved time are not silently assigned to them.

| Independent probe-free trial | H P | H D | H S | J P | J D | J S |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 25.625 | 30.261 | 23.158 | 12.434 | 11.852 | 10.388 |
| 2 | 25.441 | 32.004 | 29.164 | 9.812 | 14.912 | 13.452 |
| 3 | 29.805 | 27.741 | 25.958 | 13.893 | 19.000 | 14.291 |

| Probe-free startup time (three-trial mean) | P ms | D ms | S ms | S − D |
|---|---:|---:|---:|---:|
| HYPERRAFT | 4857.135 | 5039.203 | 5459.403 | +420.200 ms / +8.34% |
| JRAFT | 4406.233 | 4341.641 | 4356.078 | +14.437 ms / +0.33% |

Startup includes election and stability checks, not just these initialization functions; differences of means are not exclusive initialization cost.

Environment: GitHub hosted, 3 replicas in one JVM, 1 Group/inflight, replication window 1, batch limits of 32 entries/48 KiB, SHARED history, 1 GiB heap. H uses Aeron, J JRaft 1.4.1 native TCP. Both return business results after commit and Apply. Embedded ingress excludes client RPC network; real Aeron integration tests cover production RPC.

[Measured findings and next steps](findings.en.md)

Comparison boundary: H uses production receipts, deadlines and terminal metrics; J uses a native Task and this account adapter callback. Both return after commit and Apply in the stable-term first-write test, but wrapper work, callback isolation and failure handling are not identical. E2E differences are not entirely Raft algorithm differences.

## Are these timings atomic, and do they include later steps?

| View | Containment | Additive? |
|---|---|---|
| 1 → 9 → 12 → 3 → 4 → 5 | Sequential path of one request | Yes, exactly closes E2E |
| 2 | 9 + 12 | Do not add again |
| 9 | 9.1 + 9.2 + 9.3; 8 = 9.2 | Choose parent or children |
| 12 | 10 + 11 + 12.3 + 12.4 (H) | Choose parent or children; J has no independent 10/11 |
| 5 | 5.1 + 5.2 + 5.3 + 5.4 + 5.5 + 5.6 (H) | Exclusive children; never count parent twice |
| Method self | Clipped to parent, observed same-thread children subtracted; unobserved internals remain | Only within the same method partition |
| Complete calls / JVM overlays | Includes descendants / overlaps method time | Never add to method or operation partitions |

**No number is claimed to be CPU-instruction atomic.** The finest level is an observed operation/method interval, which may contain class loading, locks, JIT or scheduling. Unobserved internals remain UNKNOWN rather than receiving an invented specific cause.

### What was the old 1.1.1 12.747 ms?

Previous report, N trial 1: region 1.1 totaled 19.606 ms; `PendingWrites.admit` self clipped to 1.1 was 12.747 ms. The old probe did not enter result reservation inside the factory, so that work remained attributed to admit. 1.1.1 was a size-ranked leaf, not a stable business step.

```java
// PendingWrites.admit — unchanged admission order
if (!credits.tryAcquire()) { /* reject */ }
receipt = factory.get(); // GroupWrites.receipt -> apply.reserveWrite(...)
// Inside reserveWrite: credit -> new WriteApplication -> new ApplyResultNotification
// Then append reaches SERVER_SUBMIT: region 1.1 ENDS HERE.
// The following admit work runs later, outside the old clipped 1.1.1 bucket:
deadlines.add(receipt);
observation.admitted();
clientObservation.inflightAccepted(Operation.WRITE);
receipt.subscribe(ready, wake);
wake.run();
```

This order-preserving excerpt omits failure branches; [full source](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java). A same-thread `ApplyResultNotification` class-load event overlapped about 9.271 ms of that 12.747 ms. This establishes first-use type preparation in the region, not exclusive causation of the remainder or pure disk loading: transformation and scheduling may be inside loading. The old clipped 1.1.1 does not include 1.2, 1.3 or position 5.

![operations](operations.en.svg)

![delivery](flow.delivery.en.svg)

[Every trial: focused partitions, CPU and JVM overlays](detail.en.md) · [exact segment TSV](focused-segments.tsv).

## 1. Admission

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 19.788 | 23.298 | 16.199 | 5.065 | +11.134 ms / +219.81% | -7.099 ms / -30.47% |

Three diagnostic means; P99/P99.9=N/A.

![1](S-startup/leaves-1.en.svg)

**Work and difference。** Ingress encodes the request and reserves a local result before protocol admission. Old 1.1.1 attributed an unobserved reserveWrite call to admit self time: it was not a single receipt-registration statement taking 12 ms. This experiment measures reservation and notification construction directly. J uses its FSM task callback rather than H’s result ledger, and its admission endpoint is earlier. The gap is not all queue waiting.

**Next change and validation。** Inspect reservation and aligned loading evidence in 1.1; follow remaining method boundaries. Only 1.3 denotes the queue handoff. Preserve credit-before-binding and original-term checks when reducing objects or copies.

**Tried and ruled-out scope。** D adds observation only. S initializes notification/result types during Runtime assembly without consuming credit or executing business work. Earlier sustained-load T1/T3/T6 trials do not exclude cold initialization here.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 2. Accepted to business Apply

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 17.792 | 19.667 | 20.428 | 16.397 | +4.031 ms / +24.59% | +0.761 ms / +3.87% |

Three diagnostic means; P99/P99.9=N/A.

**Work and difference。** This is positions 9 plus 12: replication, commit, persistence acknowledgement, FSM dispatch and decoding before business computation. It is not an extra cost.

**Next change and validation。** Assign the difference to 9.1/9.2/9.3 and position 12 children; never add position 2 to E2E again.

**Tried and ruled-out scope。** Startup preparation does not remove pre-Apply safety dependencies. Movement here alone does not establish an improved commit algorithm.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 3. Business computation

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 1.270 | 1.751 | 2.417 | 1.343 | +1.074 ms / +80.02% | +0.666 ms / +38.07% |

Three diagnostic means; P99/P99.9=N/A.

![3](S-startup/leaves-3.en.svg)

**Work and difference。** Both engines execute the same account computation. This is business change calculation, not quorum waiting. First execution can still differ through class loading and JIT.

**Next change and validation。** Use prepare descendants and aligned JVM events; instrument uncovered residue instead of assuming GC. Do not acknowledge before successful business Apply.

**Tried and ruled-out scope。** Earlier startup/preload experiments remain separate. The computation algorithm is unchanged; result encoding is outside this computation boundary.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 4. State installation

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 11.176 | 3.162 | 2.562 | 2.300 | +0.262 ms / +11.38% | -0.601 ms / -18.99% |

Three diagnostic means; P99/P99.9=N/A.

![4](S-startup/leaves-4.en.svg)

**Work and difference。** This installs balances, receipts and events in the new account state. Both use the same shared history policy. These are allocations and state installation, not disk writes.

**Next change and validation。** Inspect installation/history descendants. Reducing copies must preserve immutable snapshots, receipt identity and duplicate-request behavior.

**Tried and ruled-out scope。** Installation and history policy are unchanged; three cold samples cannot attribute their movement exclusively to initialization.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 5. Result delivery

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 7.374 | 14.058 | 7.673 | 2.812 | +4.861 ms / +172.84% | -6.385 ms / -45.42% |

Three diagnostic means; P99/P99.9=N/A.

![5](S-startup/leaves-5.en.svg)

**Work and difference。** After Apply, H notifies a separate result worker. It checks term/deadline, takes bytes, removes waiting records, returns credits, dispatches a Future and decodes. The J adapter in this Benchmark also returns a business result through its FSM task callback chain, without H’s receipt ledger or separate result worker. H retains the handoff to isolate State from caller callbacks. 5.5 now brackets each retirement operation; 5.6 separates metrics, classification, Future continuations and decoding. D trial 1 also records a 14.141 ms GC pause inside the adapter callback in 5.6; this is pause overlap, not 14 ms of active Future execution.

**Next change and validation。** Optimize the largest observed call with a separate controlled change. Move initialization to component assembly; test actual cleanup/copy improvements independently. Method wall time still contains unobserved internals, and wall minus CPU is not a measured lock or scheduling wait. Keep caller continuations off State.

**Tried and ruled-out scope。** P already uses active notification. S only prepares types, classification and the decrement function earlier; notification, retirement order, failures and commit/Apply conditions remain unchanged. D/S share the fine probe plan; P/D do not. S position 5 still exceeds P by 0.299 ms with different probe coverage; this does not establish faster overall delivery.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 6. Log preparation and queue

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 7.955 | 8.256 | 8.617 | 5.520 | +3.096 ms / +56.09% | +0.361 ms / +4.37% |

Three diagnostic means; P99/P99.9=N/A.

![6](S-startup/leaves-6.en.svg)

**Work and difference。** Accepted logs still require storage-task construction and transfer to a storage worker. This includes active work and waiting for pickup. JRaft uses its own log manager and disk queue.

**Next change and validation。** Correlate submission, enqueue and actual I/O start. Change wakeups/scheduling only if residence dominates; task-construction class loading is not disk service time.

**Tried and ruled-out scope。** Autonomous storage consumption and pre-admission already exist and are unchanged. Unbounded inflight or dropped ordering is not a candidate.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 7. Leader log persistence

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 3.206 | 3.064 | 3.446 | 1.237 | +2.209 ms / +178.66% | +0.382 ms / +12.47% |

Three diagnostic means; P99/P99.9=N/A.

![7](S-startup/leaves-7.en.svg)

**Work and difference。** H writes log segments and durability operations; J performs synchronous RocksDB writes. File organization and native work differ. Wall time includes wrappers, loading and OS execution, not just device service.

**Next change and validation。** Inspect write, force and replacement calls; future changes need fsync/byte counts and failure recovery while preserving acknowledged durability.

**Tried and ruled-out scope。** File format, force and RocksDB sync are unchanged; differences here are not established initialization gains.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 8. First send to ACK

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 6.424 | 5.656 | 8.668 | 8.815 | -0.147 ms / -1.67% | +3.012 ms / +53.26% |

Three diagnostic means; P99/P99.9=N/A.

![8](S-startup/leaves-8.en.svg)

**Work and difference。** The request reaches a follower, queues, persists, returns an ACK and is consumed by the leader. RTT includes follower disk, not pure network. H identifies the winning ACK peer; the equivalent fine-grained J peer correlation remains unmeasured.

**Next change and validation。** Use H’s five children; keep missing J internals UNKNOWN. Add same-RPC receive/persistence/ACK identity before assigning a network advantage.

**Tried and ruled-out scope。** Window 1 and batch 32 entries/48 KiB are aligned. Transports remain Aeron versus native JRaft TCP; neither transport nor replication protocol changes here.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 9. Accepted to commit dispatch

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 13.589 | 15.473 | 17.321 | 14.768 | +2.553 ms / +17.29% | +1.848 ms / +11.95% |

Three diagnostic means; P99/P99.9=N/A.

![9](S-startup/leaves-9.en.svg)

**Work and difference。** 9.1 prepares/sends logs, 9.2 waits for ACK, and 9.3 dispatches commit. Position 8 is exactly 9.2. JRaft also replicates and confirms quorum; its callback does not remove that dependency.

**Next change and validation。** If 9.1 dominates, follow task construction, replication preparation and send. If 9.2 dominates, inspect position 8; if 9.3 dominates, inspect ACK consumption and commit dispatch. Do not generically blame a previous round.

**Tried and ruled-out scope。** Each JVM sends one request with empty business history and settled startup persistence. There is no preceding business backlog. The position-9 algorithm is unchanged, so movement is not a demonstrated direct initialization gain.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 10. Commit preparation and queue

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 0.706 | 0.247 | 0.597 | N/A | N/A | +0.350 ms / +141.90% |

Three diagnostic means; P99/P99.9=N/A.

![10](S-startup/leaves-10.en.svg)

**Work and difference。** H constructs a commit-position storage task and waits for storage pickup. J has no corresponding independent commit-file task; N/A does not mean all J commit scheduling is free.

**Next change and validation。** Separate task construction from queue residence. Commit-file coalescing requires independent prefix, failure and crash-recovery validation.

**Tried and ruled-out scope。** COMMIT_ONLY behavior and commit persistence ordering are preserved; coalescing is NOT RUN.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 11. Commit position persistence

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 1.173 | 1.464 | 1.202 | N/A | N/A | -0.262 ms / -17.88% |

Three diagnostic means; P99/P99.9=N/A.

![11](S-startup/leaves-11.en.svg)

**Work and difference。** After quorum, H separately persists its commit position; the current J path has no equivalent file write. This is source-confirmed extra serial work; use force children for more precise calls.

**Next change and validation。** Review metadata coalescing or recovery-derived boundaries only with a design preserving acknowledged writes and ordered Apply after crashes.

**Tried and ruled-out scope。** Commit files and recovery are unchanged; removal/coalescing is NOT RUN.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## 12. Commit dispatch to business Apply

| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |
|---:|---:|---:|---:|---:|---:|
| 4.202 | 4.194 | 3.107 | 1.629 | +1.478 ms / +90.76% | -1.087 ms / -25.92% |

Three diagnostic means; P99/P99.9=N/A.

![12](S-startup/leaves-12.en.svg)

**Work and difference。** After 10/11, H acknowledges persistence, schedules State, reads and decodes the log before business computation. J lacks H’s commit file but still dispatches its FSM and decodes.

**Next change and validation。** Compare persistence-to-acknowledgement and acknowledgement-to-computation children. Decoding is not queue wait; use complete calls and same-thread JVM evidence, retaining UNKNOWN residue.

**Tried and ruled-out scope。** This change prepares local completion types at startup, not the pre-Apply commit boundary. Earlier decoder-class preload has a separate report; experiment gains are not additive.

**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.

## Experiment ledger and reproduction

| Change | Decision scope |
|---|---|
| P → D | Adds observation, not an optimization; independent JVM differences are not an exact probe tax. |
| D → S | Moves first-use initialization only. Gains/regressions are in overview and per-position tables; semantics retained. |
| Unbounded inflight / removing persistence / user callbacks on State | Not attempted, not a way to lower measurements. |

- [delivery-summary.json](delivery-summary.json) / [stage-comparison.tsv](stage-comparison.tsv)
- [S all twelve positions and children](S-startup/leaf-index.en.md) / [D](D-detail/leaf-index.en.md) / [P](P-previous/leaf-index.en.md)
- [S complete calls](S-startup/complete-calls.tsv) / [D calls](D-detail/complete-calls.tsv) / [P calls](P-previous/complete-calls.tsv)
- [Verification](verification.md) / [Source map](source-map.md) / [Reproduction](generation/README.md)
- [Previous notification report](../2026-11-08-notification/README.en.md)

