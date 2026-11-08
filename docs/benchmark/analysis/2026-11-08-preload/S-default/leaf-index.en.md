# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 12.687 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Time outside observed methods | 5.765470 | Unresolved | `UNOBSERVED` |
| 1.1.2 | Remaining client submission work | 4.982445 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.3 | Remaining request encoding | 1.912086 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Serialize request fields | 0.027251 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 12687252 ns = 12687252 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.660 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 0.621552 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Remaining client submission work | 0.038071 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

Sum check: 659623 ns = 659623 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 6.868 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 6.868415 | Thread handoff | `UNOBSERVED` |

Sum check: 6868415 ns = 6868415 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 2.522 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Reserve indexes and bind requests | 1.815945 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.2 | Remaining admission checks / work | 0.379780 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.3 | Finish extraction and create handler | 0.265847 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.4 | Time outside observed methods | 0.036458 | Unresolved | `UNOBSERVED` |
| 1.4.5 | Remaining append-handler dispatch work | 0.023614 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

Sum check: 2521644 ns = 2521644 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 7.961 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | JRaft task creation / result callback | 3.249233 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | Publish request to Disruptor | 1.972049 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.3 | Remaining request encoding | 1.715628 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Time outside observed methods | 0.874465 | Unresolved | `UNOBSERVED` |
| 1.1.5 | Serialize request fields | 0.093745 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | Remaining JRaft lane submission | 0.055634 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 7960754 ns = 7960754 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.695 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Time outside observed methods | 0.617932 | Unresolved | `UNOBSERVED` |
| 1.2.2 | Validate requests and build log task | 0.076723 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

Sum check: 694655 ns = 694655 ns.

## HYPERRAFT 3.1  Account computation — 0.035 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 0.028233 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Read computed result | 0.004608 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | Remaining account execution work | 0.002064 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 34905 ns = 34905 ns.

## JRAFT 3.1  Account computation — 0.512 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 0.462475 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Remaining account execution work | 0.028403 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | Read computed result | 0.021079 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 511957 ns = 511957 ns.

## HYPERRAFT 4.1  Account state installation — 0.723 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Copy outbox history | 0.553625 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.2 | Install shared account history | 0.144079 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | Remaining account state installation | 0.011281 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.4 | Add outbox event | 0.005901 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.5 | Add receipt | 0.003787 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | Copy receipt history | 0.002695 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | Remaining account execution work | 0.001694 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 723062 ns = 723062 ns.

## JRAFT 4.1  Account state installation — 3.114 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 2.112969 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Install shared account history | 0.464338 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | Add receipt | 0.442578 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | Copy receipt history | 0.030166 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | Remaining account execution work | 0.024386 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | Copy outbox history | 0.021260 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | Add outbox event | 0.018184 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 3113881 ns = 3113881 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.013 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Time outside observed methods | 0.007233 | Unresolved | `UNOBSERVED` |
| 5.1.2 | Remaining account execution work | 0.005771 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 13004 ns = 13004 ns.

## HYPERRAFT 5.2  Applied to client result observation — 19.521 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Poll completion and retrieve result | 6.809412 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | Remaining result encoding | 6.536642 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.3 | Remaining request encoding | 3.538024 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.4 | Remaining result decoding | 1.955850 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.5 | Remaining request decoding | 0.289260 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.6 | Serialize result fields | 0.207809 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.7 | Time outside observed methods | 0.148919 | Unresolved | `UNOBSERVED` |
| 5.2.8 | Deserialize result fields | 0.023104 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | Find receipt | 0.011792 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

Sum check: 19520812 ns = 19520812 ns.

## JRAFT 5.1  After installation to apply marker / callback — 1.781 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining request encoding | 0.576898 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | Remaining state-machine progression | 0.472252 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.3 | Remaining result encoding | 0.243015 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.4 | Remaining result decoding | 0.213740 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.5 | Remaining request decoding | 0.213339 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | Serialize result fields | 0.028804 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | Deserialize result fields | 0.019837 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.8 | Remaining account execution work | 0.013445 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1781330 ns = 1781330 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 5.144 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Remaining storage / replication preparation | 2.904140 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | Build append storage task | 1.155901 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.3 | Register replication work | 0.663781 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | Enqueue storage work and signal consumer | 0.292006 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | Remaining replication scheduling work | 0.062156 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | Prepare peer replication request | 0.032388 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.7 | Remaining storage ticket / enqueue work | 0.017984 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | Remaining admission checks / work | 0.015529 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 5143885 ns = 5143885 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 1.723 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 1.641517 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Validate requests and build log task | 0.075001 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | Check indexes and log conflicts | 0.006653 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 1723171 ns = 1723171 ns.

## HYPERRAFT 7.1  Leader log storage call — 11.364 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | Remaining open / replace / close work | 7.323021 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.2 | FileChannel force call | 1.777133 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.3 | FileChannel write call | 1.244247 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.4 | Time outside observed methods | 0.574824 | Unresolved | `UNOBSERVED` |
| 7.1.5 | Encode / save durable metadata | 0.203231 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.6 | Remaining log segment append work | 0.183343 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.7 | Remaining log storage work | 0.040214 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | Encode log record | 0.012864 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.9 | Remaining durable state publication | 0.004749 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 11363626 ns = 11363626 ns.

## JRAFT 7.1  Leader log storage call — 3.517 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 2.898318 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Remaining RocksDB append preparation | 0.402652 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.3 | Remaining write-batch preparation | 0.131777 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | Encode and add entries to WriteBatch | 0.053549 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.5 | Time outside observed methods | 0.031089 | Unresolved | `UNOBSERVED` |

Sum check: 3517385 ns = 3517385 ns.

## HYPERRAFT 8.1  First send to follower receive — 6.509 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 6.509397 | Thread handoff | `UNOBSERVED` |

Sum check: 6509397 ns = 6509397 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.464 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.463770 | Thread handoff | `UNOBSERVED` |

Sum check: 463770 ns = 463770 ns.

## HYPERRAFT 8.3  Follower log persistence — 5.652 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 3.985201 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 1.323314 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | FileChannel write call | 0.128310 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.4 | Remaining log segment append work | 0.117931 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.5 | Time outside observed methods | 0.071864 | Unresolved | `UNOBSERVED` |
| 8.3.6 | Encode log record | 0.011261 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Encode / save durable metadata | 0.009538 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | Remaining durable state publication | 0.004448 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 5651867 ns = 5651867 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.115 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.114885 | Thread handoff | `UNOBSERVED` |

Sum check: 114885 ns = 114885 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 3.735 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 3.735244 | Thread handoff | `UNOBSERVED` |

Sum check: 3735244 ns = 3735244 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 7.284 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 7.284429 | Thread handoff | `UNOBSERVED` |

Sum check: 7284429 ns = 7284429 ns.

## HYPERRAFT 9.1  Accepted to first send — 5.189 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Remaining storage / replication preparation | 2.904140 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | Build append storage task | 1.155901 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.3 | Register replication work | 0.663781 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | Enqueue storage work and signal consumer | 0.292006 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | Remaining replication scheduling work | 0.073508 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | Prepare peer replication request | 0.065663 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | Remaining storage ticket / enqueue work | 0.017984 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | Remaining admission checks / work | 0.015529 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 5188512 ns = 5188512 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 16.475 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 16.475163 | Thread handoff | `UNOBSERVED` |

Sum check: 16475163 ns = 16475163 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.075 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.071263 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.003487 | Unresolved | `UNOBSERVED` |

Sum check: 74750 ns = 74750 ns.

## JRAFT 9.1  Accepted to first send — 4.518 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Index / cache / disk publication | 4.435881 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | Validate requests and build log task | 0.075001 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.3 | Check indexes and log conflicts | 0.006653 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 4517535 ns = 4517535 ns.

## JRAFT 9.2  First send to ACK (position 8) — 7.284 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 7.284429 | Thread handoff | `UNOBSERVED` |

Sum check: 7284429 ns = 7284429 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.065 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.065082 | Unresolved | `UNOBSERVED` |

Sum check: 65082 ns = 65082 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.666 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Time outside observed methods | 0.578028 | Unresolved | `UNOBSERVED` |
| 10.1.2 | Enqueue storage work and signal consumer | 0.045896 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | Build commit storage task | 0.017392 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.4 | Advance commit position | 0.014126 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.5 | Remaining storage ticket / enqueue work | 0.010620 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 666062 ns = 666062 ns.

## HYPERRAFT 11.1  Commit position persistence — 4.246 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 3.155881 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 1.005309 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.057568 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Encode / save durable metadata | 0.010399 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | Remaining commit record update | 0.007213 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.6 | Time outside observed methods | 0.006432 | Unresolved | `UNOBSERVED` |
| 11.1.7 | Remaining durable state publication | 0.003447 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4246249 ns = 4246249 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.666 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Time outside observed methods | 0.578028 | Unresolved | `UNOBSERVED` |
| 12.1.2 | Enqueue storage work and signal consumer | 0.045896 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | Build commit storage task | 0.017392 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.4 | Advance commit position | 0.014126 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.5 | Remaining storage ticket / enqueue work | 0.010620 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 666062 ns = 666062 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 4.246 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 3.155881 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 1.005309 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.057568 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Encode / save durable metadata | 0.010399 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | Remaining commit record update | 0.007213 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.6 | Time outside observed methods | 0.006432 | Unresolved | `UNOBSERVED` |
| 12.2.7 | Remaining durable state publication | 0.003447 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4246249 ns = 4246249 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.259 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.259278 | Unresolved | `UNOBSERVED` |

Sum check: 259278 ns = 259278 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 11.597 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Remaining request decoding | 6.672095 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | Deserialize request fields | 3.699697 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.3 | Time outside observed methods | 1.223765 | Unresolved | `UNOBSERVED` |
| 12.4.4 | Remaining account execution work | 0.001613 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 11597170 ns = 11597170 ns.

## JRAFT 12.1  Commit to account computation — 3.768 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining request decoding | 1.995338 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | Remaining state-machine progression | 1.472383 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | Time outside observed methods | 0.268341 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.026240 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.005801 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 3768103 ns = 3768103 ns.
