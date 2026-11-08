# Normal writes: Apply notification versus JRaft

[GitHub Actions 42488636855](https://github.com/smartscity/HyperRaft/actions/runs/42488636855) · P `cfad698a1f57e05f27eb2c8f49eeee770a3a52ad` · N `30e6fc72a72ade5f641f6fe8de1eb0484b9c47a6`.

P is the polling revision rerun in this experiment; N uses active notification. Both use default startup, with three independent first writes per engine/revision/probe profile. Historical reports remain intact.

**Measured after active notification: H probe-free E2E 53.033 → 41.538 ms (-11.495 ms / -21.67%); diagnostic position 5 5.649 → 7.270 ms (+1.621 ms / +28.70%).** N J probe-free E2E is 12.944 ms; H remains 28.594 ms higher, or 3.21 times J.

[Gains, costs and next steps](findings.en.md)

## Overview: E2E and core resource positions

| Metric | P ms | N ms | N − P |
|---|---:|---:|---:|
| H probe-free E2E | 53.033 | 41.538 | -11.495 ms / -21.67% |
| J probe-free E2E | 13.157 | 12.944 | -0.213 ms / -1.62% |
| H diagnostic position 5 | 5.649 | 7.270 | +1.621 ms / +28.70% |
| J diagnostic position 5 | 1.972 | 2.668 | +0.696 ms / +35.29% |

These are means of three cold first writes; P99/P99.9/capacity are N/A. Every request returns an actual business result after commit and Apply.

**Conclusion:** H normal-write result delivery no longer polls commit/Apply. Probe-free E2E changes by -11.495 ms / -21.67%; position 5 changes by +1.621 ms / +28.70%. Assess these separately; diagnostic gains are not probe-free E2E gains.

![comparison](comparison.en.svg)

![resources](N-notification/overview.en.svg)

![legend](N-notification/legend.en.svg)

![timeline](N-notification/timeline.en.svg)

Sequential path: 1 → 9 → 12 → 3 → 4 → 5. 2 = 9 + 12; 9 includes 8, and 12 includes 10/11. Resource spans overlap and are not additive. Network spans include follower persistence; thread spans can include executing code. UNKNOWN is not GC.

### Position 5: what changed

![delivery](flow.delivery.en.svg)

Encoding moves from the old Benchmark caller into production Apply but remains within position 5. N children 5.1–5.6 are not one-to-one boundary matches for P/J child IDs; compare the common position-5 total.

| Independent trial | H P probe-free ms | H N ms | J P ms | J N ms |
|---:|---:|---:|---:|---:|
| 1 | 35.367 | 52.980 | 11.886 | 14.131 |
| 2 | 56.729 | 31.536 | 11.907 | 10.487 |
| 3 | 67.002 | 40.099 | 15.677 | 14.214 |

Environment: GitHub hosted, three replicas in one JVM, one Group/inflight, batches 32 entries/48 KiB, replication window 1, SHARED history, 1 GiB heap. H uses Aeron; J native TCP. No business warmup or additional explicit class preload. The main Benchmark uses embedded ingress, excluding client RPC network; real Aeron integration tests separately verify production RPC.

Diagnostic and probe-free samples are separate JVM requests; subtraction is not an exact observer tax. Added probes mainly cover H result delivery, so diagnostic E2E is not a stable performance ranking.

## 1. Admission

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 4.814 | 2.873 | 20.636 | 4.098 | +16.537 ms / +403.50% | +15.821 ms / +328.62% |

![1](N-notification/leaves-1.en.svg)

**Trial-1 localization:** HYPERRAFT 1.1 = 19.606 ms; PendingWrites.admit: 12.747 ms; WriteCompletionTracker.submit: 2.775 ms; UNOBSERVED: 2.238 ms.

**Trial-1 localization:** JRAFT 1.1 = 2.723 ms; UNOBSERVED: 0.863 ms; JraftAccountReplica.append: 0.747 ms; AccountCodec.encode: 0.592 ms.

**Measured localization:** position 1 rises from 4.814 to 20.636 ms; ingress 1.1 averages 16.416 ms. First use and aligned loading in the added production receipt/notification path are located extra work, not all queue residence.

**Work and cause.** The request is encoded, registered with a production result receipt, then admitted by the protocol queue. N adds real production receipt, deadline and notification registration; P called append directly and later retrieved the account receipt. Business results match, but ingress work changed. J admission ends earlier at log-manager entry, before some index/cache work.

**Next change and validation.** Inspect 1.1 production ingress before 1.3 handoff and 1.4 admission. Attribute loading, allocation or waiting only with correlated events or complete calls. Reduce receipt construction or duplicate byte copies while preserving reservation before log binding.

**Tried and ruled-out scope.** This experiment replaces the old adapter with the production completion path. Earlier startup/preload and sustained-load T1/T3/T6 experiments do not isolate this first-write queue cost.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 2. Accepted to business Apply

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 19.655 | 13.417 | 23.935 | 12.722 | +11.213 ms / +88.14% | +4.281 ms / +21.78% |

**Work and cause.** This is positions 9 plus 12: replication, commit, persistence acknowledgement, FSM dispatch and decoding before business computation. It is not an extra cost.

**Next change and validation.** Assign the difference to 9.1/9.2/9.3 and position 12 children; never add position 2 to E2E again.

**Tried and ruled-out scope.** Result notification does not remove pre-Apply safety dependencies. Movement here alone does not establish an improved commit algorithm.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 3. Business computation

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 2.240 | 1.359 | 0.251 | 1.434 | -1.183 ms / -82.50% | -1.989 ms / -88.80% |

![3](N-notification/leaves-3.en.svg)

**Trial-1 localization:** HYPERRAFT 3.1 = 0.031 ms; AccountComputation.prepare: 0.026 ms; AccountComputation.result: 0.004 ms; AccountStateMachine.applyRequest: 0.002 ms.

**Trial-1 localization:** JRAFT 3.1 = 2.497 ms; AccountComputation.prepare: 2.453 ms; AccountStateMachine.applyRequest: 0.031 ms; AccountComputation.result: 0.013 ms.

**Work and cause.** Both engines execute the same account computation. This is business change calculation, not quorum waiting. First execution can still differ through class loading and JIT.

**Next change and validation.** Use prepare descendants and aligned JVM events; instrument uncovered residue instead of assuming GC. Do not acknowledge before successful business Apply.

**Tried and ruled-out scope.** Earlier startup/preload experiments remain separate. The computation algorithm is unchanged; result encoding is outside this computation boundary.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 4. State installation

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 3.411 | 2.114 | 2.753 | 2.209 | +0.544 ms / +24.63% | -0.657 ms / -19.28% |

![4](N-notification/leaves-4.en.svg)

**Trial-1 localization:** HYPERRAFT 4.1 = 3.829 ms; AccountStateMachine.install: 2.183 ms; AccountHistoryPolicy$2.install: 1.628 ms; OutboxHistory.addEvent: 0.005 ms.

**Trial-1 localization:** JRAFT 4.1 = 2.920 ms; OutboxHistory.addEvent: 1.630 ms; AccountStateMachine.install: 0.505 ms; ReceiptHistory.add: 0.441 ms.

**Work and cause.** This installs balances, receipts and events in the new account state. Both use the same shared history policy. These are allocations and state installation, not disk writes.

**Next change and validation.** Inspect installation/history descendants. Reducing copies must preserve immutable snapshots, receipt identity and duplicate-request behavior.

**Tried and ruled-out scope.** Installation and history policy are unchanged; three cold samples cannot attribute their movement exclusively to notification.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 5. Result delivery

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 5.649 | 1.972 | 7.270 | 2.668 | +4.602 ms / +172.50% | +1.621 ms / +28.70% |

![5](N-notification/leaves-5.en.svg)

**Trial-1 localization:** HYPERRAFT 5.5 = 1.665 ms; PendingWrites.finish: 1.521 ms; WriteReceipt.outcome: 0.102 ms; WriteCompletionTracker.deliver: 0.020 ms.

**Trial-1 localization:** JRAFT 5.1 = 1.845 ms; AccountCodec.encode: 0.510 ms; AccountCodec.encodeResult: 0.459 ms; FSMCallerImpl.doCommitted: 0.406 ms.

**Measured localization:** position 5 regresses by 1.621 ms on average. Cleanup/preparation 5.5 plus delivery/decode 5.6 accounts for 83.1%; notice handoff 5.3 averages only 0.242 ms. Split finish cleanup/metrics first, then validate startup initialization; this run does not identify byte copying or wakeup as the dominant cost.

**Work and cause.** P waited for the caller to observe commit/Apply, then looked up, encoded and decoded the account receipt. N encodes during Apply, publishes progress, notifies the result worker, validates the original term/deadline/success boundary, and dispatches bytes for decoding. JRaft also encodes on its FSM path and directly delivers through its task callback chain. H adds a separate result worker, retaining a handoff so caller continuations cannot block subsequent Apply.

**Next change and validation.** Commit/Apply polling is removed from the success path. Encoding, publication, cross-thread handoff, validation, byte copies and decoding remain. 5.3 includes producer notification and wakeup until consumption, not all OS wait; 5.4 separately measures the success decision. Optimize the largest measured child, such as redundant copies or first-use receipt classes. Do not run client continuations on State just to remove a handoff.

**Tried and ruled-out scope.** Implemented and checked: active notification, publication/subscription races, timeout/term termination and callback isolation. Old position 5 was not pure polling cost; encoding placement and ingress also differ. A position-5 gain need not improve E2E.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 6. Log preparation and queue

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 6.259 | 3.608 | 9.297 | 3.917 | +5.380 ms / +137.35% | +3.039 ms / +48.55% |

![6](N-notification/leaves-6.en.svg)

**Trial-1 localization:** HYPERRAFT 6.1 = 10.409 ms; ReplicaStorage.submitAppend: 4.229 ms; LeaderAppendFlow.persist: 3.991 ms; OrderedStorageQueue.submit: 1.415 ms.

**Trial-1 localization:** JRAFT 6.1 = 3.522 ms; LogManagerImpl.appendEntries: 2.949 ms; UNOBSERVED: 0.418 ms; NodeImpl.executeApplyingTasks: 0.148 ms.

**Work and cause.** Accepted logs still require storage-task construction and transfer to a storage worker. This includes active work and waiting for pickup. JRaft uses its own log manager and disk queue.

**Next change and validation.** Correlate submission, enqueue and actual I/O start. Change wakeups/scheduling only if residence dominates; task-construction class loading is not disk service time.

**Tried and ruled-out scope.** Autonomous storage consumption and pre-admission already exist and are unchanged. Unbounded inflight or dropped ordering is not a candidate.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 7. Leader log persistence

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 4.594 | 3.745 | 3.839 | 2.083 | +1.756 ms / +84.31% | -0.755 ms / -16.43% |

![7](N-notification/leaves-7.en.svg)

**Trial-1 localization:** HYPERRAFT 7.1 = 3.446 ms; DurableFileIo$1.force: 1.941 ms; AtomicStorageFile.replace: 1.000 ms; LogSegment.append: 0.217 ms.

**Trial-1 localization:** JRAFT 7.1 = 2.780 ms; RocksDB.write: 2.578 ms; RocksDBLogStorage.executeBatch: 0.098 ms; RocksDBLogStorage.addDataBatch: 0.072 ms.

**Work and cause.** H writes log segments and durability operations; J performs synchronous RocksDB writes. File organization and native work differ. Wall time includes wrappers, loading and OS execution, not just device service.

**Next change and validation.** Inspect write, force and replacement calls; future changes need fsync/byte counts and failure recovery while preserving acknowledged durability.

**Tried and ruled-out scope.** File format, force and RocksDB sync are unchanged; differences here are not established notification gains.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 8. First send to ACK

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 7.332 | 7.608 | 8.956 | 7.410 | +1.546 ms / +20.86% | +1.624 ms / +22.15% |

![8](N-notification/leaves-8.en.svg)

**Trial-1 localization:** HYPERRAFT 8.5 = 3.835 ms; UNOBSERVED: 3.835 ms.

**Trial-1 localization:** JRAFT 8.1 = 8.216 ms; UNOBSERVED: 8.216 ms.

**Work and cause.** The request reaches a follower, queues, persists, returns an ACK and is consumed by the leader. RTT includes follower disk, not pure network. H identifies the winning ACK peer; the equivalent fine-grained J peer correlation remains unmeasured.

**Next change and validation.** Use H’s five children; keep missing J internals UNKNOWN. Add same-RPC receive/persistence/ACK identity before assigning a network advantage.

**Tried and ruled-out scope.** Window 1 and batch 32 entries/48 KiB are aligned. Transports remain Aeron versus native JRaft TCP; neither transport nor replication protocol changes here.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 9. Accepted to commit dispatch

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 13.752 | 11.488 | 18.402 | 11.403 | +6.998 ms / +61.37% | +4.650 ms / +33.81% |

![9](N-notification/leaves-9.en.svg)

**Trial-1 localization:** HYPERRAFT 9.1 = 10.845 ms; ReplicaStorage.submitAppend: 4.229 ms; LeaderAppendFlow.persist: 3.991 ms; OrderedStorageQueue.submit: 1.415 ms.

**Trial-1 localization:** JRAFT 9.2 = 8.216 ms; UNOBSERVED: 8.216 ms.

**Work and cause.** 9.1 prepares/sends logs, 9.2 waits for ACK, and 9.3 dispatches commit. Position 8 is exactly 9.2. JRaft also replicates and confirms quorum; its callback does not remove that dependency.

**Next change and validation.** If 9.1 dominates, follow task construction, replication preparation and send. If 9.2 dominates, inspect position 8; if 9.3 dominates, inspect ACK consumption and commit dispatch. Do not generically blame a previous round.

**Tried and ruled-out scope.** Each JVM sends one request with empty business history and settled startup persistence. There is no preceding business backlog. The position-9 algorithm is unchanged, so movement is not a demonstrated direct notification gain.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 10. Commit preparation and queue

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 0.272 | N/A | 0.668 | N/A | N/A | +0.396 ms / +145.53% |

![10](N-notification/leaves-10.en.svg)

**Trial-1 localization:** HYPERRAFT 10.1 = 0.784 ms; OrderedStorageQueue.submit: 0.692 ms; UNOBSERVED: 0.060 ms; ReplicaStorage.submitCommit: 0.012 ms.

**Work and cause.** H constructs a commit-position storage task and waits for storage pickup. J has no corresponding independent commit-file task; N/A does not mean all J commit scheduling is free.

**Next change and validation.** Separate task construction from queue residence. Commit-file coalescing requires independent prefix, failure and crash-recovery validation.

**Tried and ruled-out scope.** COMMIT_ONLY behavior and commit persistence ordering are preserved; coalescing is NOT RUN.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 11. Commit position persistence

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 1.646 | N/A | 1.627 | N/A | N/A | -0.019 ms / -1.14% |

![11](N-notification/leaves-11.en.svg)

**Trial-1 localization:** HYPERRAFT 11.1 = 1.414 ms; DurableFileIo$1.force: 0.736 ms; AtomicStorageFile.replace: 0.618 ms; DurableFileIo$1.write: 0.039 ms.

**Work and cause.** After quorum, H separately persists its commit position; the current J path has no equivalent file write. This is source-confirmed extra serial work; use force children for more precise calls.

**Next change and validation.** Review metadata coalescing or recovery-derived boundaries only with a design preserving acknowledged writes and ordered Apply after crashes.

**Tried and ruled-out scope.** Commit files and recovery are unchanged; removal/coalescing is NOT RUN.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## 12. Commit dispatch to business Apply

| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |
|---:|---:|---:|---:|---:|---:|
| 5.903 | 1.929 | 5.534 | 1.319 | +4.215 ms / +319.59% | -0.370 ms / -6.26% |

![12](N-notification/leaves-12.en.svg)

**Trial-1 localization:** HYPERRAFT 12.4 = 6.203 ms; AccountCodec.decode: 5.034 ms; UNOBSERVED: 1.158 ms; AccountCodec.readRequest: 0.009 ms.

**Trial-1 localization:** JRAFT 12.1 = 1.421 ms; AccountCodec.decode: 0.629 ms; FSMCallerImpl.doCommitted: 0.539 ms; UNOBSERVED: 0.222 ms.

**Work and cause.** After 10/11, H acknowledges persistence, schedules State, reads and decodes the log before business computation. J lacks H’s commit file but still dispatches its FSM and decodes.

**Next change and validation.** Compare persistence-to-acknowledgement and acknowledgement-to-computation children. Decoding is not queue wait; use complete calls and same-thread JVM evidence, retaining UNKNOWN residue.

**Tried and ruled-out scope.** This change affects post-Apply delivery, not the pre-Apply commit boundary. Earlier decoder-class preload has a separate report; experiment gains are not additive.

**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.

## Evidence and reproduction

- [notification-summary.json](notification-summary.json) / [stage-comparison.tsv](stage-comparison.tsv)
- [N complete leaves](N-notification/leaf-index.en.md) / [P](P-polling/leaf-index.en.md)
- [N calls](N-notification/complete-calls.tsv) / [P calls](P-polling/complete-calls.tsv)
- [Verification](verification.md) / [Source map](source-map.md) / [Reproduction](generation/README.md)
- [Previous preload report](../2026-11-08-preload/README.en.md)
