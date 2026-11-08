# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 5.073 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Time outside observed methods | 2.512838 | Unresolved | `UNOBSERVED` |
| 1.1.2 | Remaining client submission work | 1.297827 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.3 | Remaining request encoding | 1.232154 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Serialize request fields | 0.029916 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 5072735 ns = 5072735 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 2.251 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 2.129742 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Remaining client submission work | 0.121407 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

Sum check: 2251149 ns = 2251149 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 1.913 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 1.912766 | Thread handoff | `UNOBSERVED` |

Sum check: 1912766 ns = 1912766 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 22.436 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Finish extraction and create handler | 18.836830 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.2 | Reserve indexes and bind requests | 2.180116 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.3 | Remaining admission checks / work | 1.297586 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.4 | Remaining append-handler dispatch work | 0.088145 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4.5 | Time outside observed methods | 0.033714 | Unresolved | `UNOBSERVED` |

Sum check: 22436391 ns = 22436391 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 4.712 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | JRaft task creation / result callback | 1.834601 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | Remaining request encoding | 1.142546 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | Time outside observed methods | 1.096323 | Unresolved | `UNOBSERVED` |
| 1.1.4 | Publish request to Disruptor | 0.500145 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | Serialize request fields | 0.076503 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | Remaining JRaft lane submission | 0.061926 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 4712044 ns = 4712044 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.156 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Validate requests and build log task | 0.078627 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 1.2.2 | Time outside observed methods | 0.077672 | Unresolved | `UNOBSERVED` |

Sum check: 156299 ns = 156299 ns.

## HYPERRAFT 3.1  Account computation — 28.090 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Remaining account execution work | 23.234334 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | Compute account result / change set | 4.813169 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | Read computed result | 0.042680 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 28090183 ns = 28090183 ns.

## JRAFT 3.1  Account computation — 18.786 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Remaining account execution work | 13.006391 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | Compute account result / change set | 4.471214 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | Read computed result | 1.308023 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 18785628 ns = 18785628 ns.

## HYPERRAFT 4.1  Account state installation — 0.234 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 0.195265 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Install shared account history | 0.017744 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | Add outbox event | 0.006231 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.4 | Add receipt | 0.004448 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.5 | Copy outbox history | 0.003938 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.6 | Copy receipt history | 0.003396 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | Remaining account execution work | 0.002544 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 233566 ns = 233566 ns.

## JRAFT 4.1  Account state installation — 2.609 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Add receipt | 1.610622 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.2 | Remaining account state installation | 0.561571 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | Install shared account history | 0.344003 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | Remaining account execution work | 0.034575 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.5 | Copy receipt history | 0.022262 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | Copy outbox history | 0.020708 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | Add outbox event | 0.015038 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 2608779 ns = 2608779 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.073 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining account execution work | 0.063489 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.2 | Time outside observed methods | 0.009037 | Unresolved | `UNOBSERVED` |

Sum check: 72526 ns = 72526 ns.

## HYPERRAFT 5.2  Applied to client result observation — 7.978 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Poll completion and retrieve result | 5.369830 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | Remaining request encoding | 0.921363 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | Remaining result encoding | 0.563845 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | Remaining request decoding | 0.406520 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | Remaining result decoding | 0.387034 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | Deserialize result fields | 0.203270 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.7 | Time outside observed methods | 0.076072 | Unresolved | `UNOBSERVED` |
| 5.2.8 | Serialize result fields | 0.038582 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.9 | Find receipt | 0.011732 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

Sum check: 7978248 ns = 7978248 ns.

## JRAFT 5.1  After installation to apply marker / callback — 2.251 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining request encoding | 0.811857 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | Remaining state-machine progression | 0.502350 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.3 | Remaining result encoding | 0.310231 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.4 | Remaining request decoding | 0.308737 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.5 | Remaining result decoding | 0.229188 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | Serialize result fields | 0.036819 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | Remaining account execution work | 0.026129 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.8 | Deserialize result fields | 0.025929 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

Sum check: 2251240 ns = 2251240 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 7.793 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Remaining storage / replication preparation | 2.875627 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | Build append storage task | 1.897187 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.3 | Register replication work | 1.812549 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | Enqueue storage work and signal consumer | 0.705288 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | Prepare peer replication request | 0.334325 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.6 | Remaining replication scheduling work | 0.132375 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.7 | Remaining storage ticket / enqueue work | 0.018766 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | Remaining admission checks / work | 0.016401 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 7792518 ns = 7792518 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.711 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 3.287989 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Time outside observed methods | 0.271050 | Unresolved | `UNOBSERVED` |
| 6.1.3 | Validate requests and build log task | 0.134742 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | Check indexes and log conflicts | 0.017222 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3711003 ns = 3711003 ns.

## HYPERRAFT 7.1  Leader log storage call — 5.981 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | FileChannel force call | 2.648162 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | Remaining open / replace / close work | 1.640497 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | FileChannel write call | 0.764731 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.4 | Remaining log segment append work | 0.457284 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.5 | Remaining durable state publication | 0.272339 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |
| 7.1.6 | Encode log record | 0.092834 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.7 | Time outside observed methods | 0.055123 | Unresolved | `UNOBSERVED` |
| 7.1.8 | Remaining log storage work | 0.033232 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.9 | Encode / save durable metadata | 0.017142 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |

Sum check: 5981344 ns = 5981344 ns.

## JRAFT 7.1  Leader log storage call — 1.550 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 1.181526 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Remaining write-batch preparation | 0.223920 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | Encode and add entries to WriteBatch | 0.058359 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | Remaining RocksDB append preparation | 0.058167 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | Time outside observed methods | 0.028084 | Unresolved | `UNOBSERVED` |

Sum check: 1550056 ns = 1550056 ns.

## HYPERRAFT 8.1  First send to follower receive — 4.865 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 4.865156 | Thread handoff | `UNOBSERVED` |

Sum check: 4865156 ns = 4865156 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.286 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.285702 | Thread handoff | `UNOBSERVED` |

Sum check: 285702 ns = 285702 ns.

## HYPERRAFT 8.3  Follower log persistence — 2.044 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 1.327132 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 0.403584 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | Time outside observed methods | 0.128128 | Unresolved | `UNOBSERVED` |
| 8.3.4 | Remaining log segment append work | 0.083737 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.5 | FileChannel write call | 0.076573 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.6 | Encode log record | 0.011361 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Encode / save durable metadata | 0.009648 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | Remaining durable state publication | 0.003888 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2044051 ns = 2044051 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.236 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.235544 | Thread handoff | `UNOBSERVED` |

Sum check: 235544 ns = 235544 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 3.799 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 3.799054 | Thread handoff | `UNOBSERVED` |

Sum check: 3799054 ns = 3799054 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 6.711 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 6.710993 | Thread handoff | `UNOBSERVED` |

Sum check: 6710993 ns = 6710993 ns.

## HYPERRAFT 9.1  Accepted to first send — 7.792 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Remaining storage / replication preparation | 2.875627 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | Build append storage task | 1.897187 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.3 | Register replication work | 1.812549 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | Enqueue storage work and signal consumer | 0.705288 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | Prepare peer replication request | 0.334325 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.6 | Remaining replication scheduling work | 0.132348 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.7 | Remaining storage ticket / enqueue work | 0.018766 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | Remaining admission checks / work | 0.016401 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 7792491 ns = 7792491 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 11.230 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 11.229507 | Thread handoff | `UNOBSERVED` |

Sum check: 11229507 ns = 11229507 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.232 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.228256 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.003707 | Unresolved | `UNOBSERVED` |

Sum check: 231963 ns = 231963 ns.

## JRAFT 9.1  Accepted to first send — 6.802 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Time outside observed methods | 3.361596 | Unresolved | `UNOBSERVED` |
| 9.1.2 | Index / cache / disk publication | 3.287989 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.3 | Validate requests and build log task | 0.134742 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | Check indexes and log conflicts | 0.017222 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 6801549 ns = 6801549 ns.

## JRAFT 9.2  First send to ACK (position 8) — 6.711 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 6.710993 | Thread handoff | `UNOBSERVED` |

Sum check: 6710993 ns = 6710993 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.739 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.738651 | Unresolved | `UNOBSERVED` |

Sum check: 738651 ns = 738651 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.135 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Build commit storage task | 0.078745 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.2 | Enqueue storage work and signal consumer | 0.035106 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | Advance commit position | 0.010720 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | Remaining storage ticket / enqueue work | 0.010268 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 134839 ns = 134839 ns.

## HYPERRAFT 11.1  Commit position persistence — 1.954 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 1.131516 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 0.758919 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.038252 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Encode / save durable metadata | 0.009908 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | Time outside observed methods | 0.006231 | Unresolved | `UNOBSERVED` |
| 11.1.6 | Remaining commit record update | 0.005782 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | Remaining durable state publication | 0.003856 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1954464 ns = 1954464 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.135 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Build commit storage task | 0.078745 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.2 | Enqueue storage work and signal consumer | 0.035106 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | Advance commit position | 0.010720 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | Remaining storage ticket / enqueue work | 0.010268 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

Sum check: 134839 ns = 134839 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 1.954 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 1.131516 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 0.758919 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.038252 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Encode / save durable metadata | 0.009908 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | Time outside observed methods | 0.006231 | Unresolved | `UNOBSERVED` |
| 12.2.6 | Remaining commit record update | 0.005782 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | Remaining durable state publication | 0.003856 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1954464 ns = 1954464 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.055 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.055127 | Unresolved | `UNOBSERVED` |

Sum check: 55127 ns = 55127 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 9.643 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Remaining request decoding | 8.035515 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | Time outside observed methods | 1.597396 | Unresolved | `UNOBSERVED` |
| 12.4.3 | Deserialize request fields | 0.008456 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | Remaining account execution work | 0.002054 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 9643421 ns = 9643421 ns.

## JRAFT 12.1  Commit to account computation — 1.353 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining state-machine progression | 0.607095 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | Remaining request decoding | 0.604701 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | Time outside observed methods | 0.116064 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.018765 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.005971 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1352596 ns = 1352596 ns.
