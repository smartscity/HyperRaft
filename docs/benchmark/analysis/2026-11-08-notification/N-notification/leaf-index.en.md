# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 19.606 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Retain receipt and deadline | 12.746891 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1.2 | Remaining production write admission | 2.775050 | Memory work | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1.3 | Time outside observed methods | 2.238015 | Unresolved | `UNOBSERVED` |
| 1.1.4 | Remaining client submission work | 0.948345 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.5 | Remaining byte encoding work (shared method) | 0.872322 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.6 | Serialize request fields | 0.025377 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 19606000 ns = 19606000 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.628 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 0.559038 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Retain receipt and deadline | 0.068892 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |

Sum check: 627930 ns = 627930 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 3.214 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 3.213800 | Thread handoff | `UNOBSERVED` |

Sum check: 3213800 ns = 3213800 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 0.506 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Remaining admission checks / work | 0.228488 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | Finish extraction and create handler | 0.178204 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | Reserve indexes and bind requests | 0.069203 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | Time outside observed methods | 0.016214 | Unresolved | `UNOBSERVED` |
| 1.4.5 | Remaining append-handler dispatch work | 0.014331 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

Sum check: 506440 ns = 506440 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 2.723 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Time outside observed methods | 0.863460 | Unresolved | `UNOBSERVED` |
| 1.1.2 | JRaft task creation / result callback | 0.746617 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.3 | Remaining byte encoding work (shared method) | 0.591668 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Publish request to Disruptor | 0.396879 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | Serialize request fields | 0.070754 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | Remaining JRaft lane submission | 0.054050 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 2723428 ns = 2723428 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.136 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Validate requests and build log task | 0.086388 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 1.2.2 | Time outside observed methods | 0.049132 | Unresolved | `UNOBSERVED` |

Sum check: 135520 ns = 135520 ns.

## HYPERRAFT 3.1  Account computation — 0.031 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 0.025648 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Read computed result | 0.004146 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | Remaining account execution work | 0.001652 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 31446 ns = 31446 ns.

## JRAFT 3.1  Account computation — 2.497 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 2.452856 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Remaining account execution work | 0.031406 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | Read computed result | 0.012859 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 2497121 ns = 2497121 ns.

## HYPERRAFT 4.1  Account state installation — 3.829 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 2.182834 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Install shared account history | 1.628282 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | Add outbox event | 0.004837 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.4 | Copy outbox history | 0.004696 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.5 | Add receipt | 0.003816 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | Copy receipt history | 0.003005 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | Remaining account execution work | 0.001672 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 3829142 ns = 3829142 ns.

## JRAFT 4.1  Account state installation — 2.920 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Add outbox event | 1.629896 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.2 | Remaining account state installation | 0.505089 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | Add receipt | 0.440994 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | Install shared account history | 0.293294 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.5 | Copy receipt history | 0.018578 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | Remaining account execution work | 0.018437 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | Copy outbox history | 0.013470 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

Sum check: 2919758 ns = 2919758 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.657 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining byte encoding work (shared method) | 0.392401 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | Remaining result encoding | 0.177554 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.3 | Remaining result encoding and retention | 0.037114 | Compute / codec | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1.4 | Time outside observed methods | 0.022925 | Unresolved | `UNOBSERVED` |
| 5.1.5 | Serialize result fields | 0.021021 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.6 | Remaining account execution work | 0.006399 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 657414 ns = 657414 ns.

## HYPERRAFT 5.2  Apply marker to progress and notice publication — 0.114 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Time outside observed methods | 0.114189 | Unresolved | `UNOBSERVED` |

Sum check: 114189 ns = 114189 ns.

## HYPERRAFT 5.3  Notice publication to consumption, including wakeup — 0.139 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.3.1 | Cross-thread operations / handoff, internals unknown | 0.139116 | Thread handoff | `UNOBSERVED` |

Sum check: 139116 ns = 139116 ns.

## HYPERRAFT 5.4  Notice consumption to success decision — 0.045 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.4.1 | Validate result, term and deadline | 0.037686 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4.2 | Consume notices and expired receipts | 0.004657 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4.3 | Consume notice | 0.002313 | Thread handoff | `io.hyperraft.server.write.WriteNotice.consumed` |

Sum check: 44656 ns = 44656 ns.

## HYPERRAFT 5.5  Success decision to delivery start — 1.665 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.5.1 | Remove receipt and return credit | 1.520532 | Memory work | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5.2 | Validate result, term and deadline | 0.102192 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5.3 | Dispatch result and caller continuation | 0.019729 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5.4 | Consume notices and expired receipts | 0.014421 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5.5 | Copy result bytes | 0.004396 | Memory work | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5.6 | Time outside observed methods | 0.003686 | Unresolved | `UNOBSERVED` |

Sum check: 1664956 ns = 1664956 ns.

## HYPERRAFT 5.6  Delivery and decode to caller completion — 1.350 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.6.1 | Dispatch result and caller continuation | 0.963097 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.6.2 | Remaining byte decoding work (shared method) | 0.199986 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6.3 | Remaining result decoding | 0.167478 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6.4 | Deserialize result fields | 0.019789 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

Sum check: 1350350 ns = 1350350 ns.

## JRAFT 5.1  After installation to apply marker / callback — 1.845 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining byte encoding work (shared method) | 0.510056 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | Remaining result encoding | 0.459481 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.3 | Remaining state-machine progression | 0.406463 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.4 | Remaining byte decoding work (shared method) | 0.207658 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.5 | Remaining result decoding | 0.183161 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | Serialize result fields | 0.046108 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | Deserialize result fields | 0.022944 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.8 | Remaining account execution work | 0.009304 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1845175 ns = 1845175 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 10.409 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Build append storage task | 4.229435 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.2 | Remaining storage / replication preparation | 3.991341 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | Enqueue storage work and signal consumer | 1.415086 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.4 | Register replication work | 0.701479 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.5 | Remaining replication scheduling work | 0.045899 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | Remaining storage ticket / enqueue work | 0.015493 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.7 | Remaining admission checks / work | 0.010155 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 10408888 ns = 10408888 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.522 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 2.948771 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Time outside observed methods | 0.418241 | Unresolved | `UNOBSERVED` |
| 6.1.3 | Validate requests and build log task | 0.148279 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | Check indexes and log conflicts | 0.006240 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3521531 ns = 3521531 ns.

## HYPERRAFT 7.1  Leader log storage call — 3.446 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | FileChannel force call | 1.941265 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | Remaining open / replace / close work | 1.000212 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | Remaining log segment append work | 0.217201 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | FileChannel write call | 0.128541 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | Time outside observed methods | 0.087740 | Unresolved | `UNOBSERVED` |
| 7.1.6 | Remaining log storage work | 0.033529 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.7 | Encode log record | 0.024777 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.8 | Encode / save durable metadata | 0.008973 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | Remaining durable state publication | 0.004146 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 3446384 ns = 3446384 ns.

## JRAFT 7.1  Leader log storage call — 2.780 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 2.577831 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Remaining write-batch preparation | 0.098066 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | Encode and add entries to WriteBatch | 0.072096 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | Remaining RocksDB append preparation | 0.022043 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | Time outside observed methods | 0.009674 | Unresolved | `UNOBSERVED` |

Sum check: 2779710 ns = 2779710 ns.

## HYPERRAFT 8.1  First send to follower receive — 1.492 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 1.491900 | Thread handoff | `UNOBSERVED` |

Sum check: 1491900 ns = 1491900 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.378 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.378451 | Thread handoff | `UNOBSERVED` |

Sum check: 378451 ns = 378451 ns.

## HYPERRAFT 8.3  Follower log persistence — 2.146 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 1.426413 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 0.430367 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | Remaining log segment append work | 0.104255 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.4 | FileChannel write call | 0.086368 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | Time outside observed methods | 0.076203 | Unresolved | `UNOBSERVED` |
| 8.3.6 | Encode log record | 0.012068 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Encode / save durable metadata | 0.007151 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | Remaining durable state publication | 0.003294 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2146119 ns = 2146119 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.112 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.111504 | Thread handoff | `UNOBSERVED` |

Sum check: 111504 ns = 111504 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 3.835 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 3.835181 | Thread handoff | `UNOBSERVED` |

Sum check: 3835181 ns = 3835181 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 8.216 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 8.216439 | Thread handoff | `UNOBSERVED` |

Sum check: 8216439 ns = 8216439 ns.

## HYPERRAFT 9.1  Accepted to first send — 10.845 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Build append storage task | 4.229435 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.2 | Remaining storage / replication preparation | 3.991341 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | Enqueue storage work and signal consumer | 1.415086 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.4 | Register replication work | 0.701479 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.5 | Remaining replication scheduling work | 0.292693 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | Prepare peer replication request | 0.188850 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | Remaining storage ticket / enqueue work | 0.015493 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | Remaining admission checks / work | 0.010155 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 10844532 ns = 10844532 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 7.963 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 7.963155 | Thread handoff | `UNOBSERVED` |

Sum check: 7963155 ns = 7963155 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.167 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.157103 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.009524 | Unresolved | `UNOBSERVED` |

Sum check: 166627 ns = 166627 ns.

## JRAFT 9.1  Accepted to first send — 4.498 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Index / cache / disk publication | 2.948771 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | Time outside observed methods | 1.394618 | Unresolved | `UNOBSERVED` |
| 9.1.3 | Validate requests and build log task | 0.148279 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | Check indexes and log conflicts | 0.006240 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 4497908 ns = 4497908 ns.

## JRAFT 9.2  First send to ACK (position 8) — 8.216 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 8.216439 | Thread handoff | `UNOBSERVED` |

Sum check: 8216439 ns = 8216439 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.044 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.044025 | Unresolved | `UNOBSERVED` |

Sum check: 44025 ns = 44025 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.784 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Enqueue storage work and signal consumer | 0.692035 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.2 | Time outside observed methods | 0.059949 | Unresolved | `UNOBSERVED` |
| 10.1.3 | Build commit storage task | 0.011607 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.4 | Advance commit position | 0.010366 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.5 | Remaining storage ticket / enqueue work | 0.009814 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 783771 ns = 783771 ns.

## HYPERRAFT 11.1  Commit position persistence — 1.414 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 0.736050 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 0.617655 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.039278 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Encode / save durable metadata | 0.007191 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | Time outside observed methods | 0.005979 | Unresolved | `UNOBSERVED` |
| 11.1.6 | Remaining commit record update | 0.004736 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | Remaining durable state publication | 0.003005 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1413894 ns = 1413894 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.784 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Enqueue storage work and signal consumer | 0.692035 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.2 | Time outside observed methods | 0.059949 | Unresolved | `UNOBSERVED` |
| 12.1.3 | Build commit storage task | 0.011607 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.4 | Advance commit position | 0.010366 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.5 | Remaining storage ticket / enqueue work | 0.009814 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 783771 ns = 783771 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 1.414 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 0.736050 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 0.617655 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.039278 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Encode / save durable metadata | 0.007191 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | Time outside observed methods | 0.005979 | Unresolved | `UNOBSERVED` |
| 12.2.6 | Remaining commit record update | 0.004736 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | Remaining durable state publication | 0.003005 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1413894 ns = 1413894 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.055 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.055132 | Unresolved | `UNOBSERVED` |

Sum check: 55132 ns = 55132 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 6.203 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Remaining byte decoding work (shared method) | 5.034376 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | Time outside observed methods | 1.158055 | Unresolved | `UNOBSERVED` |
| 12.4.3 | Deserialize request fields | 0.008513 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | Remaining account execution work | 0.002294 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 6203238 ns = 6203238 ns.

## JRAFT 12.1  Commit to account computation — 1.421 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining byte decoding work (shared method) | 0.628552 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | Remaining state-machine progression | 0.538539 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | Time outside observed methods | 0.222009 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.025898 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.006209 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1421207 ns = 1421207 ns.
