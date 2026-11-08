# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 6.925 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Remaining client submission work | 2.854834 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.2 | Time outside observed methods | 2.730373 | Unresolved | `UNOBSERVED` |
| 1.1.3 | Remaining request encoding | 1.153025 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | Serialize request fields | 0.187140 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 6925372 ns = 6925372 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 3.334 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 3.307982 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Remaining client submission work | 0.025578 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

Sum check: 3333560 ns = 3333560 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 1.487 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 1.487018 | Thread handoff | `UNOBSERVED` |

Sum check: 1487018 ns = 1487018 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 40.578 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Finish extraction and create handler | 38.556576 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.2 | Reserve indexes and bind requests | 1.113190 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.3 | Remaining admission checks / work | 0.753539 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.4 | Time outside observed methods | 0.129812 | Unresolved | `UNOBSERVED` |
| 1.4.5 | Remaining append-handler dispatch work | 0.024396 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

Sum check: 40577513 ns = 40577513 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 6.088 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | JRaft task creation / result callback | 2.679637 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | Remaining request encoding | 1.508971 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | Time outside observed methods | 1.071623 | Unresolved | `UNOBSERVED` |
| 1.1.4 | Publish request to Disruptor | 0.652119 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | Serialize request fields | 0.117449 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | Remaining JRaft lane submission | 0.058409 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 6088208 ns = 6088208 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.564 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Time outside observed methods | 0.480255 | Unresolved | `UNOBSERVED` |
| 1.2.2 | Validate requests and build log task | 0.083626 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

Sum check: 563881 ns = 563881 ns.

## HYPERRAFT 3.1  Account computation — 39.345 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Remaining account execution work | 35.566854 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | Compute account result / change set | 3.772110 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | Read computed result | 0.006101 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 39345065 ns = 39345065 ns.

## JRAFT 3.1  Account computation — 21.917 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Remaining account execution work | 15.650888 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | Compute account result / change set | 6.189758 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | Read computed result | 0.076503 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 21917149 ns = 21917149 ns.

## HYPERRAFT 4.1  Account state installation — 0.053 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 0.013585 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Install shared account history | 0.013464 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | Remaining account execution work | 0.008646 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.4 | Add outbox event | 0.005380 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.5 | Add receipt | 0.004118 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | Copy outbox history | 0.003958 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | Copy receipt history | 0.003457 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |

Sum check: 52608 ns = 52608 ns.

## JRAFT 4.1  Account state installation — 2.418 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 1.049201 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Add receipt | 0.744843 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.3 | Install shared account history | 0.466300 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | Copy receipt history | 0.058078 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | Add outbox event | 0.051787 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.6 | Remaining account execution work | 0.028503 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | Copy outbox history | 0.019266 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

Sum check: 2417978 ns = 2417978 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.051 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Time outside observed methods | 0.026630 | Unresolved | `UNOBSERVED` |
| 5.1.2 | Remaining account execution work | 0.024256 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 50886 ns = 50886 ns.

## HYPERRAFT 5.2  Applied to client result observation — 15.400 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Poll completion and retrieve result | 8.824288 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | Remaining request encoding | 3.054738 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | Remaining result encoding | 1.258453 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | Remaining request decoding | 1.070229 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | Remaining result decoding | 0.839079 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | Time outside observed methods | 0.283450 | Unresolved | `UNOBSERVED` |
| 5.2.7 | Deserialize result fields | 0.030888 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.8 | Serialize result fields | 0.026660 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.9 | Find receipt | 0.012674 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

Sum check: 15400459 ns = 15400459 ns.

## JRAFT 5.1  After installation to apply marker / callback — 4.483 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining request encoding | 1.741285 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | Remaining result decoding | 0.811938 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.3 | Remaining state-machine progression | 0.720517 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.4 | Remaining result encoding | 0.634605 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | Remaining request decoding | 0.432899 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | Remaining account execution work | 0.068198 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.7 | Serialize result fields | 0.041437 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | Deserialize result fields | 0.031699 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

Sum check: 4482578 ns = 4482578 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 6.434 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Register replication work | 2.386630 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.2 | Remaining storage / replication preparation | 2.043609 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | Build append storage task | 1.171870 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.4 | Enqueue storage work and signal consumer | 0.690721 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | Remaining storage ticket / enqueue work | 0.124372 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.6 | Remaining admission checks / work | 0.016801 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 6434003 ns = 6434003 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.361 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 3.087163 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Validate requests and build log task | 0.138659 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | Time outside observed methods | 0.127508 | Unresolved | `UNOBSERVED` |
| 6.1.4 | Check indexes and log conflicts | 0.007674 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3361004 ns = 3361004 ns.

## HYPERRAFT 7.1  Leader log storage call — 4.346 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | FileChannel force call | 1.705867 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | Remaining open / replace / close work | 1.492660 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | Remaining log segment append work | 0.806437 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | FileChannel write call | 0.152735 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | Encode log record | 0.072265 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.6 | Time outside observed methods | 0.066314 | Unresolved | `UNOBSERVED` |
| 7.1.7 | Remaining log storage work | 0.034855 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | Encode / save durable metadata | 0.010450 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | Remaining durable state publication | 0.004609 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4346192 ns = 4346192 ns.

## JRAFT 7.1  Leader log storage call — 1.727 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 1.069920 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Encode and add entries to WriteBatch | 0.549376 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.3 | Remaining write-batch preparation | 0.075912 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | Remaining RocksDB append preparation | 0.020809 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | Time outside observed methods | 0.010530 | Unresolved | `UNOBSERVED` |

Sum check: 1726547 ns = 1726547 ns.

## HYPERRAFT 8.1  First send to follower receive — 2.432 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 2.431735 | Thread handoff | `UNOBSERVED` |

Sum check: 2431735 ns = 2431735 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.439 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.439170 | Thread handoff | `UNOBSERVED` |

Sum check: 439170 ns = 439170 ns.

## HYPERRAFT 8.3  Follower log persistence — 4.235 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 1.971545 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 1.215241 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | Time outside observed methods | 0.638804 | Unresolved | `UNOBSERVED` |
| 8.3.4 | FileChannel write call | 0.261709 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | Remaining log segment append work | 0.110446 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.6 | Encode log record | 0.013976 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Remaining durable state publication | 0.013925 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |
| 8.3.8 | Encode / save durable metadata | 0.009388 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |

Sum check: 4235034 ns = 4235034 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.228 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.227987 | Thread handoff | `UNOBSERVED` |

Sum check: 227987 ns = 227987 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 2.017 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 2.017219 | Thread handoff | `UNOBSERVED` |

Sum check: 2017219 ns = 2017219 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 8.869 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 8.868912 | Thread handoff | `UNOBSERVED` |

Sum check: 8868912 ns = 8868912 ns.

## HYPERRAFT 9.1  Accepted to first send — 7.150 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Register replication work | 2.386630 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.2 | Remaining storage / replication preparation | 2.060621 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | Build append storage task | 1.181097 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.4 | Enqueue storage work and signal consumer | 0.690721 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | Remaining replication scheduling work | 0.366304 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | Remaining storage ticket / enqueue work | 0.327492 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.7 | Prepare peer replication request | 0.119904 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.8 | Remaining admission checks / work | 0.016801 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 7149570 ns = 7149570 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 9.351 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 9.351145 | Thread handoff | `UNOBSERVED` |

Sum check: 9351145 ns = 9351145 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.219 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.214851 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.004028 | Unresolved | `UNOBSERVED` |

Sum check: 218879 ns = 218879 ns.

## JRAFT 9.1  Accepted to first send — 8.199 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Time outside observed methods | 4.965479 | Unresolved | `UNOBSERVED` |
| 9.1.2 | Index / cache / disk publication | 3.087163 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.3 | Validate requests and build log task | 0.138659 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | Check indexes and log conflicts | 0.007674 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 8198975 ns = 8198975 ns.

## JRAFT 9.2  First send to ACK (position 8) — 8.869 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 8.868912 | Thread handoff | `UNOBSERVED` |

Sum check: 8868912 ns = 8868912 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.054 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.053620 | Unresolved | `UNOBSERVED` |

Sum check: 53620 ns = 53620 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.455 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Time outside observed methods | 0.334644 | Unresolved | `UNOBSERVED` |
| 10.1.2 | Enqueue storage work and signal consumer | 0.056286 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | Advance commit position | 0.029556 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | Build commit storage task | 0.018235 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | Remaining storage ticket / enqueue work | 0.010348 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1.6 | Finish extraction and create handler | 0.005441 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 454510 ns = 454510 ns.

## HYPERRAFT 11.1  Commit position persistence — 2.138 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 1.157083 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 0.833126 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.115977 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Encode / save durable metadata | 0.011291 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | Remaining commit record update | 0.007915 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.6 | Time outside observed methods | 0.007814 | Unresolved | `UNOBSERVED` |
| 11.1.7 | Remaining durable state publication | 0.004388 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2137594 ns = 2137594 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.455 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Time outside observed methods | 0.334644 | Unresolved | `UNOBSERVED` |
| 12.1.2 | Enqueue storage work and signal consumer | 0.056286 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | Advance commit position | 0.029556 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | Build commit storage task | 0.018235 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | Remaining storage ticket / enqueue work | 0.010348 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1.6 | Finish extraction and create handler | 0.005441 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 454510 ns = 454510 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 2.138 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 1.157083 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 0.833126 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.115977 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Encode / save durable metadata | 0.011291 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | Remaining commit record update | 0.007915 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.6 | Time outside observed methods | 0.007814 | Unresolved | `UNOBSERVED` |
| 12.2.7 | Remaining durable state publication | 0.004388 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2137594 ns = 2137594 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.163 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.162624 | Unresolved | `UNOBSERVED` |

Sum check: 162624 ns = 162624 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 5.982 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Remaining request decoding | 3.101566 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | Deserialize request fields | 1.614657 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.3 | Time outside observed methods | 1.258179 | Unresolved | `UNOBSERVED` |
| 12.4.4 | Remaining account execution work | 0.007835 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 5982237 ns = 5982237 ns.

## JRAFT 12.1  Commit to account computation — 3.259 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining request decoding | 1.362326 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | Remaining state-machine progression | 1.338532 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | Time outside observed methods | 0.528978 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.020588 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.008807 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 3259231 ns = 3259231 ns.
