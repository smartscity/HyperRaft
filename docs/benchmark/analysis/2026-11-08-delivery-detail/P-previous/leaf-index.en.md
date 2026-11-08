# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 15.144 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | Unobserved work inside admission | 9.466155 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | Remaining production write admission | 2.521614 | Memory work | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | Time outside observed methods | 1.261173 | Unresolved | `UNOBSERVED` |
| 1.1 | Remaining client submission work | 1.045962 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | Remaining byte encoding work (shared method) | 0.830876 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | Serialize request fields | 0.018532 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 15144312 ns = 15144312 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.319 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2 | Publish request to bounded queue | 0.301761 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | Unobserved work inside admission | 0.017202 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |

Sum check: 318963 ns = 318963 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 2.047 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3 | Cross-thread operations / handoff, internals unknown | 2.046967 | Thread handoff | `UNOBSERVED` |

Sum check: 2046967 ns = 2046967 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 0.528 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4 | Remaining admission checks / work | 0.227715 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | Finish extraction and create handler | 0.221699 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | Reserve indexes and bind requests | 0.056365 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | Time outside observed methods | 0.011354 | Unresolved | `UNOBSERVED` |
| 1.4 | Remaining append-handler dispatch work | 0.011123 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

Sum check: 528256 ns = 528256 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 2.881 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | JRaft task creation / result callback | 0.768296 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | Time outside observed methods | 0.730885 | Unresolved | `UNOBSERVED` |
| 1.1 | Publish request to Disruptor | 0.658763 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | Remaining byte encoding work (shared method) | 0.531770 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | Serialize request fields | 0.133072 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | Remaining JRaft lane submission | 0.058111 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 2880897 ns = 2880897 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.000 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|

Sum check: 0 ns = 0 ns.

## HYPERRAFT 3.1  Account computation — 0.440 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | Compute account result / change set | 0.366892 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | Remaining account execution work | 0.064151 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | Read computed result | 0.009115 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 440158 ns = 440158 ns.

## JRAFT 3.1  Account computation — 1.384 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | Compute account result / change set | 1.328809 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | Remaining account execution work | 0.042751 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | Read computed result | 0.012016 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 1383576 ns = 1383576 ns.

## HYPERRAFT 4.1  Account state installation — 27.345 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Add receipt | 26.472879 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Remaining account state installation | 0.501560 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Install shared account history | 0.303421 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Copy receipt history | 0.040568 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Copy outbox history | 0.009743 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | Remaining account execution work | 0.009257 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | Add outbox event | 0.007872 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 27345300 ns = 27345300 ns.

## JRAFT 4.1  Account state installation — 2.062 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Add receipt | 0.975755 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Remaining account state installation | 0.636093 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Install shared account history | 0.353182 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Remaining account execution work | 0.058190 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | Copy receipt history | 0.016570 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Copy outbox history | 0.011894 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | Add outbox event | 0.009898 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 2061582 ns = 2061582 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.602 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | Remaining byte encoding work (shared method) | 0.364110 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Remaining result encoding | 0.148392 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | Time outside observed methods | 0.037966 | Unresolved | `UNOBSERVED` |
| 5.1 | Remaining result encoding and retention | 0.024754 | Compute / codec | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | Serialize result fields | 0.015858 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Remaining account execution work | 0.010805 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 601885 ns = 601885 ns.

## HYPERRAFT 5.2  Apply marker to progress and notice publication — 0.128 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2 | Time outside observed methods | 0.127616 | Unresolved | `UNOBSERVED` |

Sum check: 127616 ns = 127616 ns.

## HYPERRAFT 5.3  Notice publication to consumption, including wakeup — 0.317 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.3 | Cross-thread operations / handoff, internals unknown | 0.316770 | Thread handoff | `UNOBSERVED` |

Sum check: 316770 ns = 316770 ns.

## HYPERRAFT 5.4  Notice consumption to success decision — 0.038 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.4 | Validate result, term and deadline | 0.033206 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | Consume notices and expired receipts | 0.004076 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | Consume notice | 0.000986 | Thread handoff | `io.hyperraft.server.write.WriteNotice.consumed` |

Sum check: 38268 ns = 38268 ns.

## HYPERRAFT 5.5  Success decision to delivery start — 4.291 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.5 | Remove receipt and return credit | 4.161912 | Memory work | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | Validate result, term and deadline | 0.095297 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | Dispatch result and caller continuation | 0.016075 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | Consume notices and expired receipts | 0.012331 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | Time outside observed methods | 0.003832 | Unresolved | `UNOBSERVED` |
| 5.5 | Copy result bytes | 0.002044 | Memory work | `io.hyperraft.runtime.state.WriteApplication.bytes` |

Sum check: 4291491 ns = 4291491 ns.

## HYPERRAFT 5.6  Delivery and decode to caller completion — 4.586 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.6 | Dispatch result and caller continuation | 2.947695 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.6 | Remaining byte decoding work (shared method) | 0.840804 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | Remaining result decoding | 0.777992 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | Deserialize result fields | 0.019760 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

Sum check: 4586251 ns = 4586251 ns.

## JRAFT 5.1  After installation to apply marker / callback — 1.556 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | Remaining byte encoding work (shared method) | 0.544867 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Remaining state-machine progression | 0.363810 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | Remaining result decoding | 0.203863 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | Remaining result encoding | 0.201748 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | Remaining byte decoding work (shared method) | 0.173141 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | Serialize result fields | 0.033008 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Deserialize result fields | 0.022039 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | Remaining account execution work | 0.013538 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1556014 ns = 1556014 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 7.986 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Remaining storage / replication preparation | 3.119096 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | Build append storage task | 1.857724 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | Register replication work | 1.720929 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | Enqueue storage work and signal consumer | 0.853204 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | Remaining replication scheduling work | 0.273117 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1 | Remaining storage ticket / enqueue work | 0.097997 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | Prepare peer replication request | 0.053642 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1 | Remaining admission checks / work | 0.010100 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 7985809 ns = 7985809 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.576 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Index / cache / disk publication | 2.770071 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | Time outside observed methods | 0.662480 | Unresolved | `UNOBSERVED` |
| 6.1 | Validate requests and build log task | 0.139183 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | Check indexes and log conflicts | 0.004506 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3576240 ns = 3576240 ns.

## HYPERRAFT 7.1  Leader log storage call — 4.506 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | FileChannel force call | 2.517948 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | FileChannel write call | 0.873925 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | Remaining open / replace / close work | 0.444712 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | Remaining log segment append work | 0.432260 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | Remaining log storage work | 0.134752 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | Time outside observed methods | 0.067156 | Unresolved | `UNOBSERVED` |
| 7.1 | Encode / save durable metadata | 0.015548 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | Encode log record | 0.015095 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | Remaining durable state publication | 0.004283 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4505679 ns = 4505679 ns.

## JRAFT 7.1  Leader log storage call — 0.706 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | RocksDB write including native internals | 0.501704 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1 | Remaining write-batch preparation | 0.093170 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | Encode and add entries to WriteBatch | 0.077336 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | Remaining RocksDB append preparation | 0.022276 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | Time outside observed methods | 0.011145 | Unresolved | `UNOBSERVED` |

Sum check: 705631 ns = 705631 ns.

## HYPERRAFT 8.1  First send to follower receive — 1.581 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 1.580947 | Thread handoff | `UNOBSERVED` |

Sum check: 1580947 ns = 1580947 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.352 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2 | Cross-thread operations / handoff, internals unknown | 0.351666 | Thread handoff | `UNOBSERVED` |

Sum check: 351666 ns = 351666 ns.

## HYPERRAFT 8.3  Follower log persistence — 3.419 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3 | FileChannel force call | 2.037942 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | Remaining open / replace / close work | 1.003474 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | Remaining log segment append work | 0.144025 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | Time outside observed methods | 0.107267 | Unresolved | `UNOBSERVED` |
| 8.3 | FileChannel write call | 0.090764 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | Encode / save durable metadata | 0.019849 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | Encode log record | 0.013642 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | Remaining durable state publication | 0.002292 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 3419255 ns = 3419255 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.448 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4 | Cross-thread operations / handoff, internals unknown | 0.447858 | Thread handoff | `UNOBSERVED` |

Sum check: 447858 ns = 447858 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 1.286 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5 | Cross-thread operations / handoff, internals unknown | 1.285957 | Thread handoff | `UNOBSERVED` |

Sum check: 1285957 ns = 1285957 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 7.650 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 7.650486 | Thread handoff | `UNOBSERVED` |

Sum check: 7650486 ns = 7650486 ns.

## HYPERRAFT 9.1  Accepted to first send — 7.774 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Remaining storage / replication preparation | 3.119096 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | Build append storage task | 1.857724 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | Register replication work | 1.720929 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | Enqueue storage work and signal consumer | 0.853204 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | Remaining storage ticket / enqueue work | 0.097997 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | Remaining replication scheduling work | 0.061188 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | Prepare peer replication request | 0.053642 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | Remaining admission checks / work | 0.010100 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 7773880 ns = 7773880 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 7.086 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 7.085683 | Thread handoff | `UNOBSERVED` |

Sum check: 7085683 ns = 7085683 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.231 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Advance commit position | 0.229032 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | Time outside observed methods | 0.002079 | Unresolved | `UNOBSERVED` |

Sum check: 231111 ns = 231111 ns.

## JRAFT 9.1  Accepted to first send — 5.111 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Index / cache / disk publication | 2.770071 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | Time outside observed methods | 2.197618 | Unresolved | `UNOBSERVED` |
| 9.1 | Validate requests and build log task | 0.139183 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | Check indexes and log conflicts | 0.004506 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 5111378 ns = 5111378 ns.

## JRAFT 9.2  First send to ACK (position 8) — 7.650 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 7.650486 | Thread handoff | `UNOBSERVED` |

Sum check: 7650486 ns = 7650486 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.054 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Time outside observed methods | 0.054046 | Unresolved | `UNOBSERVED` |

Sum check: 54046 ns = 54046 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.262 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1 | Time outside observed methods | 0.191538 | Unresolved | `UNOBSERVED` |
| 10.1 | Advance commit position | 0.034023 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | Enqueue storage work and signal consumer | 0.019478 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | Build commit storage task | 0.010182 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1 | Remaining storage ticket / enqueue work | 0.004914 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | Finish extraction and create handler | 0.002054 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 262189 ns = 262189 ns.

## HYPERRAFT 11.1  Commit position persistence — 0.795 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1 | FileChannel force call | 0.364125 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | Remaining open / replace / close work | 0.359185 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | FileChannel write call | 0.052710 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | Encode / save durable metadata | 0.007857 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | Time outside observed methods | 0.006213 | Unresolved | `UNOBSERVED` |
| 11.1 | Remaining commit record update | 0.003179 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | Remaining durable state publication | 0.001835 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 795104 ns = 795104 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.262 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Time outside observed methods | 0.191538 | Unresolved | `UNOBSERVED` |
| 12.1 | Advance commit position | 0.034023 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | Enqueue storage work and signal consumer | 0.019478 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | Build commit storage task | 0.010182 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1 | Remaining storage ticket / enqueue work | 0.004914 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | Finish extraction and create handler | 0.002054 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 262189 ns = 262189 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 0.795 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2 | FileChannel force call | 0.364125 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | Remaining open / replace / close work | 0.359185 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | FileChannel write call | 0.052710 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | Encode / save durable metadata | 0.007857 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | Time outside observed methods | 0.006213 | Unresolved | `UNOBSERVED` |
| 12.2 | Remaining commit record update | 0.003179 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | Remaining durable state publication | 0.001835 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 795104 ns = 795104 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.109 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3 | Time outside observed methods | 0.109474 | Unresolved | `UNOBSERVED` |

Sum check: 109474 ns = 109474 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 2.230 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4 | Remaining byte decoding work (shared method) | 1.178698 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | Time outside observed methods | 1.032723 | Unresolved | `UNOBSERVED` |
| 12.4 | Deserialize request fields | 0.014855 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | Remaining account execution work | 0.003922 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 2230198 ns = 2230198 ns.

## JRAFT 12.1  Commit to account computation — 1.256 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Remaining state-machine progression | 0.498243 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | Remaining byte decoding work (shared method) | 0.469541 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | Time outside observed methods | 0.270367 | Unresolved | `UNOBSERVED` |
| 12.1 | Deserialize request fields | 0.013136 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | Remaining account execution work | 0.004797 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1256084 ns = 1256084 ns.
