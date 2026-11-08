# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 5.607 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Time outside observed methods | 3.303386 | Unresolved | `UNOBSERVED` |
| 1.1.2 | Remaining request encoding | 1.656507 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | Remaining client submission work | 0.534519 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.4 | Serialize request fields | 0.112711 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

Sum check: 5607123 ns = 5607123 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 1.653 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Publish request to bounded queue | 1.534218 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | Remaining client submission work | 0.118512 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

Sum check: 1652730 ns = 1652730 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 1.832 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3.1 | Cross-thread operations / handoff, internals unknown | 1.832065 | Thread handoff | `UNOBSERVED` |

Sum check: 1832065 ns = 1832065 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 0.616 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4.1 | Remaining admission checks / work | 0.273932 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | Finish extraction and create handler | 0.253945 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | Reserve indexes and bind requests | 0.041448 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | Time outside observed methods | 0.029024 | Unresolved | `UNOBSERVED` |
| 1.4.5 | Remaining append-handler dispatch work | 0.017172 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

Sum check: 615521 ns = 615521 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 4.557 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1.1 | Time outside observed methods | 2.367896 | Unresolved | `UNOBSERVED` |
| 1.1.2 | Remaining request encoding | 0.652589 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | Serialize request fields | 0.597587 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.4 | Publish request to Disruptor | 0.518278 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | JRaft task creation / result callback | 0.378909 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.6 | Remaining JRaft lane submission | 0.041348 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |

Sum check: 4556607 ns = 4556607 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.264 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2.1 | Time outside observed methods | 0.185374 | Unresolved | `UNOBSERVED` |
| 1.2.2 | Validate requests and build log task | 0.078296 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

Sum check: 263670 ns = 263670 ns.

## HYPERRAFT 3.1  Account computation — 1.209 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 1.182050 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Remaining account execution work | 0.020869 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | Read computed result | 0.005831 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 1208750 ns = 1208750 ns.

## JRAFT 3.1  Account computation — 0.993 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1.1 | Compute account result / change set | 0.849407 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | Remaining account execution work | 0.121708 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | Read computed result | 0.021601 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 992716 ns = 992716 ns.

## HYPERRAFT 4.1  Account state installation — 2.910 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Add receipt | 2.309839 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.2 | Remaining account state installation | 0.485689 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | Install shared account history | 0.056063 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | Copy receipt history | 0.017613 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | Copy outbox history | 0.014658 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.6 | Remaining account execution work | 0.013324 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | Add outbox event | 0.012694 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 2909880 ns = 2909880 ns.

## JRAFT 4.1  Account state installation — 2.036 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1.1 | Remaining account state installation | 0.824070 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | Add receipt | 0.749662 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.3 | Install shared account history | 0.322973 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | Remaining account execution work | 0.076914 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.5 | Copy receipt history | 0.025037 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | Copy outbox history | 0.021400 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | Add outbox event | 0.015609 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 2035665 ns = 2035665 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 0.049 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Time outside observed methods | 0.034685 | Unresolved | `UNOBSERVED` |
| 5.1.2 | Remaining account execution work | 0.014177 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 48862 ns = 48862 ns.

## HYPERRAFT 5.2  Applied to client result observation — 9.546 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2.1 | Poll completion and retrieve result | 7.072674 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | Remaining request encoding | 1.009648 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | Remaining result encoding | 0.510575 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | Remaining request decoding | 0.403864 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | Remaining result decoding | 0.269644 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | Time outside observed methods | 0.218177 | Unresolved | `UNOBSERVED` |
| 5.2.7 | Serialize result fields | 0.025267 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.8 | Deserialize result fields | 0.024767 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | Find receipt | 0.010890 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

Sum check: 9545506 ns = 9545506 ns.

## JRAFT 5.1  After installation to apply marker / callback — 2.527 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1.1 | Remaining state-machine progression | 0.807980 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.2 | Remaining request encoding | 0.588169 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.3 | Remaining request decoding | 0.360764 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.4 | Remaining result encoding | 0.322033 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | Remaining result decoding | 0.293239 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | Deserialize result fields | 0.091100 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.7 | Serialize result fields | 0.037891 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | Remaining account execution work | 0.025518 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 2526694 ns = 2526694 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 15.988 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Build append storage task | 8.508451 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.2 | Remaining storage / replication preparation | 5.539217 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | Register replication work | 1.359892 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | Enqueue storage work and signal consumer | 0.466922 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | Remaining storage ticket / enqueue work | 0.103785 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.6 | Remaining admission checks / work | 0.009968 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 15988235 ns = 15988235 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 3.040 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1.1 | Index / cache / disk publication | 2.836983 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | Validate requests and build log task | 0.121397 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | Time outside observed methods | 0.073737 | Unresolved | `UNOBSERVED` |
| 6.1.4 | Check indexes and log conflicts | 0.007845 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3039962 ns = 3039962 ns.

## HYPERRAFT 7.1  Leader log storage call — 4.728 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | Remaining open / replace / close work | 2.186590 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.2 | FileChannel force call | 2.008595 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.3 | Remaining log segment append work | 0.207428 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | FileChannel write call | 0.169756 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | Time outside observed methods | 0.055134 | Unresolved | `UNOBSERVED` |
| 7.1.6 | Encode log record | 0.043922 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.7 | Remaining log storage work | 0.034164 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | Encode / save durable metadata | 0.018113 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | Remaining durable state publication | 0.004318 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 4728020 ns = 4728020 ns.

## JRAFT 7.1  Leader log storage call — 2.883 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1.1 | RocksDB write including native internals | 2.599800 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1.2 | Encode and add entries to WriteBatch | 0.091531 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.3 | Remaining write-batch preparation | 0.078196 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | Remaining RocksDB append preparation | 0.071423 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | Time outside observed methods | 0.042290 | Unresolved | `UNOBSERVED` |

Sum check: 2883240 ns = 2883240 ns.

## HYPERRAFT 8.1  First send to follower receive — 1.863 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 1.863190 | Thread handoff | `UNOBSERVED` |

Sum check: 1863190 ns = 1863190 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.251 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2.1 | Cross-thread operations / handoff, internals unknown | 0.250602 | Thread handoff | `UNOBSERVED` |

Sum check: 250602 ns = 250602 ns.

## HYPERRAFT 8.3  Follower log persistence — 3.971 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3.1 | FileChannel force call | 2.863304 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | Remaining open / replace / close work | 0.513570 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | FileChannel write call | 0.406840 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.4 | Time outside observed methods | 0.080371 | Unresolved | `UNOBSERVED` |
| 8.3.5 | Remaining log segment append work | 0.080299 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.6 | Encode log record | 0.013987 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | Encode / save durable metadata | 0.009608 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | Remaining durable state publication | 0.003396 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 3971375 ns = 3971375 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.101 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4.1 | Cross-thread operations / handoff, internals unknown | 0.101406 | Thread handoff | `UNOBSERVED` |

Sum check: 101406 ns = 101406 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 2.270 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5.1 | Cross-thread operations / handoff, internals unknown | 2.269627 | Thread handoff | `UNOBSERVED` |

Sum check: 2269627 ns = 2269627 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 7.635 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1.1 | Cross-thread operations / handoff, internals unknown | 7.635353 | Thread handoff | `UNOBSERVED` |

Sum check: 7635353 ns = 7635353 ns.

## HYPERRAFT 9.1  Accepted to first send — 16.640 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Build append storage task | 8.517508 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.2 | Remaining storage / replication preparation | 5.556529 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | Register replication work | 1.359892 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | Remaining storage ticket / enqueue work | 0.525093 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.5 | Enqueue storage work and signal consumer | 0.466922 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.6 | Prepare peer replication request | 0.117239 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | Remaining replication scheduling work | 0.086612 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.8 | Remaining admission checks / work | 0.009968 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

Sum check: 16639763 ns = 16639763 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 8.456 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 8.456200 | Thread handoff | `UNOBSERVED` |

Sum check: 8456200 ns = 8456200 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.108 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Advance commit position | 0.105277 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | Time outside observed methods | 0.003055 | Unresolved | `UNOBSERVED` |

Sum check: 108332 ns = 108332 ns.

## JRAFT 9.1  Accepted to first send — 4.936 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1.1 | Index / cache / disk publication | 2.836983 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | Time outside observed methods | 1.970062 | Unresolved | `UNOBSERVED` |
| 9.1.3 | Validate requests and build log task | 0.121397 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | Check indexes and log conflicts | 0.007845 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 4936287 ns = 4936287 ns.

## JRAFT 9.2  First send to ACK (position 8) — 7.635 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2.1 | Cross-thread operations / handoff, internals unknown | 7.635353 | Thread handoff | `UNOBSERVED` |

Sum check: 7635353 ns = 7635353 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.047 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3.1 | Time outside observed methods | 0.047288 | Unresolved | `UNOBSERVED` |

Sum check: 47288 ns = 47288 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.325 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1.1 | Time outside observed methods | 0.251632 | Unresolved | `UNOBSERVED` |
| 10.1.2 | Enqueue storage work and signal consumer | 0.024486 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | Advance commit position | 0.023184 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | Build commit storage task | 0.012773 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | Remaining storage ticket / enqueue work | 0.006412 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1.6 | Finish extraction and create handler | 0.006401 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 324888 ns = 324888 ns.

## HYPERRAFT 11.1  Commit position persistence — 2.036 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1.1 | FileChannel force call | 0.868514 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | Remaining open / replace / close work | 0.803582 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | FileChannel write call | 0.281296 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | Encode / save durable metadata | 0.067706 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | Time outside observed methods | 0.006503 | Unresolved | `UNOBSERVED` |
| 11.1.6 | Remaining commit record update | 0.005190 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | Remaining durable state publication | 0.003246 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2036037 ns = 2036037 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.325 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Time outside observed methods | 0.251632 | Unresolved | `UNOBSERVED` |
| 12.1.2 | Enqueue storage work and signal consumer | 0.024486 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | Advance commit position | 0.023184 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | Build commit storage task | 0.012773 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | Remaining storage ticket / enqueue work | 0.006412 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1.6 | Finish extraction and create handler | 0.006401 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

Sum check: 324888 ns = 324888 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 2.036 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2.1 | FileChannel force call | 0.868514 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | Remaining open / replace / close work | 0.803582 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | FileChannel write call | 0.281296 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | Encode / save durable metadata | 0.067706 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | Time outside observed methods | 0.006503 | Unresolved | `UNOBSERVED` |
| 12.2.6 | Remaining commit record update | 0.005190 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | Remaining durable state publication | 0.003246 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 2036037 ns = 2036037 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.073 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3.1 | Time outside observed methods | 0.072595 | Unresolved | `UNOBSERVED` |

Sum check: 72595 ns = 72595 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 5.760 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4.1 | Time outside observed methods | 2.643659 | Unresolved | `UNOBSERVED` |
| 12.4.2 | Remaining request decoding | 2.629416 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.3 | Remaining account execution work | 0.267821 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 12.4.4 | Deserialize request fields | 0.219110 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |

Sum check: 5760006 ns = 5760006 ns.

## JRAFT 12.1  Commit to account computation — 2.009 ms

| Leaf | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1.1 | Remaining state-machine progression | 1.158275 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | Remaining request decoding | 0.623977 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | Time outside observed methods | 0.201447 | Unresolved | `UNOBSERVED` |
| 12.1.4 | Deserialize request fields | 0.018554 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | Remaining account execution work | 0.006782 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 2009035 ns = 2009035 ns.
