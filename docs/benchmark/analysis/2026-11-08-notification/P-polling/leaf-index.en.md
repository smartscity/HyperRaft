# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 2.488 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Remaining client submission work | 1.035203 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.2 | Time outside observed methods | 0.858112 | Unresolved | `UNOBSERVED` |
| 1.1.3 | Remaining byte encoding work (shared method) | 0.572159 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Serialize request fields | 0.022132 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 2487606 ns = 2487606 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.809 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 0.795358 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Remaining client submission work | 0.013680 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

Sum check: 809038 ns = 809038 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 0.829 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 0.828868 | Thread handoff | `UNOBSERVED` |

Sum check: 828868 ns = 828868 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 0.515 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Remaining admission checks / work | 0.267146 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | Finish extraction and create handler | 0.183912 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | Reserve indexes and bind requests | 0.033049 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | Remaining append-handler dispatch work | 0.020541 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4.5 | Time outside observed methods | 0.010696 | Unresolved | `UNOBSERVED` |

Sum check: 515344 ns = 515344 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 2.564 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | JRaft task creation / result callback | 0.888977 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | Time outside observed methods | 0.697523 | Unresolved | `UNOBSERVED` |
| 1.1.3 | Remaining byte encoding work (shared method) | 0.521814 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Publish request to Disruptor | 0.330790 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | Serialize request fields | 0.068221 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | Remaining JRaft lane submission | 0.056724 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 2564049 ns = 2564049 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.189 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Time outside observed methods | 0.096754 | Unresolved | `UNOBSERVED` |
| 1.2.2 | Validate requests and build log task | 0.092307 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

Sum check: 189061 ns = 189061 ns.

## HYPERRAFT 3.1  Account computation — 4.470 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 4.259160 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Read computed result | 0.197002 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | Remaining account execution work | 0.013850 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 4470012 ns = 4470012 ns.

## JRAFT 3.1  Account computation — 2.022 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 1.970149 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Remaining account execution work | 0.038227 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | Read computed result | 0.014031 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 2022407 ns = 2022407 ns.

## HYPERRAFT 4.1  Account state installation — 2.170 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Install shared account history | 2.106171 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.2 | Add outbox event | 0.023124 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.3 | Remaining account state installation | 0.014411 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.4 | Copy outbox history | 0.013590 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.5 | Remaining account execution work | 0.004817 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | Add receipt | 0.003976 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.7 | Copy receipt history | 0.003886 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |

Sum check: 2169975 ns = 2169975 ns.

## JRAFT 4.1  Account state installation — 1.429 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Install shared account history | 0.482976 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.2 | Remaining account state installation | 0.448195 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | Add receipt | 0.427653 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | Copy receipt history | 0.023054 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | Remaining account execution work | 0.020750 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | Copy outbox history | 0.015413 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | Add outbox event | 0.011377 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 1429418 ns = 1429418 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.029 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Time outside observed methods | 0.015633 | Unresolved | `UNOBSERVED` |
| 5.1.2 | Remaining account execution work | 0.013110 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 28743 ns = 28743 ns.

## HYPERRAFT 5.2  Applied to client result observation — 7.534 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Poll completion and retrieve result | 5.409195 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | Remaining byte decoding work (shared method) | 0.607790 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.3 | Serialize result fields | 0.466881 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.4 | Remaining byte encoding work (shared method) | 0.411591 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.5 | Time outside observed methods | 0.301657 | Unresolved | `UNOBSERVED` |
| 5.2.6 | Remaining result decoding | 0.165785 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.7 | Remaining result encoding | 0.142891 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.8 | Deserialize result fields | 0.017677 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | Find receipt | 0.010175 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

Sum check: 7533642 ns = 7533642 ns.

## JRAFT 5.1  After installation to apply marker / callback — 1.906 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining state-machine progression | 0.663775 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.2 | Remaining byte encoding work (shared method) | 0.446994 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.3 | Remaining result decoding | 0.251772 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.4 | Remaining result encoding | 0.181828 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | Remaining byte decoding work (shared method) | 0.169942 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | Deserialize result fields | 0.138746 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.7 | Serialize result fields | 0.034270 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | Remaining account execution work | 0.018437 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1905764 ns = 1905764 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 4.955 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Remaining storage / replication preparation | 1.916680 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | Enqueue storage work and signal consumer | 1.516186 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.3 | Build append storage task | 0.885662 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.4 | Register replication work | 0.492860 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.5 | Remaining replication scheduling work | 0.078177 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | Prepare peer replication request | 0.046278 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.7 | Remaining storage ticket / enqueue work | 0.011638 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | Remaining admission checks / work | 0.007060 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 4954541 ns = 4954541 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.482 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 2.935460 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Time outside observed methods | 0.427924 | Unresolved | `UNOBSERVED` |
| 6.1.3 | Validate requests and build log task | 0.111585 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | Check indexes and log conflicts | 0.007030 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3481999 ns = 3481999 ns.

## HYPERRAFT 7.1  Leader log storage call — 5.138 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | FileChannel force call | 2.262513 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | Remaining log segment append work | 1.874666 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.3 | Remaining open / replace / close work | 0.770882 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.4 | FileChannel write call | 0.138555 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | Time outside observed methods | 0.046469 | Unresolved | `UNOBSERVED` |
| 7.1.6 | Remaining log storage work | 0.023065 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.7 | Encode log record | 0.012579 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.8 | Encode / save durable metadata | 0.006379 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | Remaining durable state publication | 0.003315 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 5138423 ns = 5138423 ns.

## JRAFT 7.1  Leader log storage call — 2.050 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 1.845415 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Remaining write-batch preparation | 0.112596 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | Encode and add entries to WriteBatch | 0.061231 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | Remaining RocksDB append preparation | 0.021622 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | Time outside observed methods | 0.009555 | Unresolved | `UNOBSERVED` |

Sum check: 2050419 ns = 2050419 ns.

## HYPERRAFT 8.1  First send to follower receive — 0.956 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 0.956337 | Thread handoff | `UNOBSERVED` |

Sum check: 956337 ns = 956337 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.266 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.265563 | Thread handoff | `UNOBSERVED` |

Sum check: 265563 ns = 265563 ns.

## HYPERRAFT 8.3  Follower log persistence — 4.308 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 2.075065 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 1.886355 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | Remaining log segment append work | 0.136512 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.4 | FileChannel write call | 0.122211 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | Time outside observed methods | 0.065537 | Unresolved | `UNOBSERVED` |
| 8.3.6 | Encode log record | 0.010115 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Encode / save durable metadata | 0.008492 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | Remaining durable state publication | 0.003956 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4308243 ns = 4308243 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.137 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.136874 | Thread handoff | `UNOBSERVED` |

Sum check: 136874 ns = 136874 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 2.448 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 2.448457 | Thread handoff | `UNOBSERVED` |

Sum check: 2448457 ns = 2448457 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 5.160 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 5.159956 | Thread handoff | `UNOBSERVED` |

Sum check: 5159956 ns = 5159956 ns.

## HYPERRAFT 9.1  Accepted to first send — 4.927 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Remaining storage / replication preparation | 1.916680 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | Enqueue storage work and signal consumer | 1.516186 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.3 | Build append storage task | 0.885662 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.4 | Register replication work | 0.492860 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.5 | Remaining replication scheduling work | 0.050355 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | Prepare peer replication request | 0.046278 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | Remaining storage ticket / enqueue work | 0.011638 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | Remaining admission checks / work | 0.007060 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 4926719 ns = 4926719 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 8.115 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 8.115474 | Thread handoff | `UNOBSERVED` |

Sum check: 8115474 ns = 8115474 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.039 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.037085 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.001742 | Unresolved | `UNOBSERVED` |

Sum check: 38827 ns = 38827 ns.

## JRAFT 9.1  Accepted to first send — 3.468 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Index / cache / disk publication | 2.935460 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | Time outside observed methods | 0.414334 | Unresolved | `UNOBSERVED` |
| 9.1.3 | Validate requests and build log task | 0.111585 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | Check indexes and log conflicts | 0.007030 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3468409 ns = 3468409 ns.

## JRAFT 9.2  First send to ACK (position 8) — 5.160 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 5.159956 | Thread handoff | `UNOBSERVED` |

Sum check: 5159956 ns = 5159956 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.041 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.041231 | Unresolved | `UNOBSERVED` |

Sum check: 41231 ns = 41231 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.155 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Time outside observed methods | 0.090173 | Unresolved | `UNOBSERVED` |
| 10.1.2 | Advance commit position | 0.029184 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.3 | Enqueue storage work and signal consumer | 0.019119 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.4 | Build commit storage task | 0.010736 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | Remaining storage ticket / enqueue work | 0.005838 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 155050 ns = 155050 ns.

## HYPERRAFT 11.1  Commit position persistence — 1.245 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 0.615732 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 0.530386 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.042974 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Remaining commit record update | 0.040831 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.5 | Encode / save durable metadata | 0.007461 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.6 | Time outside observed methods | 0.004567 | Unresolved | `UNOBSERVED` |
| 11.1.7 | Remaining durable state publication | 0.003324 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1245275 ns = 1245275 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.155 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Time outside observed methods | 0.090173 | Unresolved | `UNOBSERVED` |
| 12.1.2 | Advance commit position | 0.029184 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.3 | Enqueue storage work and signal consumer | 0.019119 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.4 | Build commit storage task | 0.010736 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | Remaining storage ticket / enqueue work | 0.005838 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 155050 ns = 155050 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 1.245 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 0.615732 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 0.530386 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.042974 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Remaining commit record update | 0.040831 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.5 | Encode / save durable metadata | 0.007461 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.6 | Time outside observed methods | 0.004567 | Unresolved | `UNOBSERVED` |
| 12.2.7 | Remaining durable state publication | 0.003324 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1245275 ns = 1245275 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.356 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.355967 | Unresolved | `UNOBSERVED` |

Sum check: 355967 ns = 355967 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 7.347 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Remaining byte decoding work (shared method) | 6.245584 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | Time outside observed methods | 1.093581 | Unresolved | `UNOBSERVED` |
| 12.4.3 | Deserialize request fields | 0.006159 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | Remaining account execution work | 0.001502 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 7346826 ns = 7346826 ns.

## JRAFT 12.1  Commit to account computation — 1.435 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining state-machine progression | 0.611406 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | Remaining byte decoding work (shared method) | 0.593178 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | Time outside observed methods | 0.210673 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.015293 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.004537 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1435087 ns = 1435087 ns.
