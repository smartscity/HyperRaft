# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 23.010 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | Acquire credit, create result and register | 11.043746 | Memory work | `io.hyperraft.runtime.state.PendingApplyResults.reserve` |
| 1.1 | Remaining receipt construction and append call | 5.087844 | Memory work | `io.hyperraft.server.write.GroupWrites.receipt` |
| 1.1 | Remaining validation and receipt factory call | 3.685702 | Memory work | `io.hyperraft.server.write.GroupWrites.accept` |
| 1.1 | Time outside observed methods | 1.095460 | Unresolved | `UNOBSERVED` |
| 1.1 | Remaining client submission work | 0.833432 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | Remaining byte encoding work (shared method) | 0.644909 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | Remaining production write admission | 0.439829 | Memory work | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | GroupWrites.lambda$receipt$2 | 0.057157 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |
| 1.1 | Serialize request fields | 0.052236 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.024355 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | Unobserved work inside admission | 0.020262 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | Remaining local result reservation entry | 0.017895 | Memory work | `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` |
| 1.1 | GroupWrites.lambda$accept$0 | 0.004877 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$accept$0` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.002170 | Unresolved | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

Sum check: 23009874 ns = 23009874 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.584 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2 | Publish request to bounded queue | 0.567400 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | GroupWrites.lambda$receipt$2 | 0.016887 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |

Sum check: 584287 ns = 584287 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 3.505 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3 | Cross-thread operations / handoff, internals unknown | 3.504660 | Thread handoff | `UNOBSERVED` |

Sum check: 3504660 ns = 3504660 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 1.352 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4 | Finish extraction and create handler | 0.785451 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | Remaining admission checks / work | 0.346028 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | Reserve indexes and bind requests | 0.107268 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | Time outside observed methods | 0.079003 | Unresolved | `UNOBSERVED` |
| 1.4 | Remaining append-handler dispatch work | 0.014904 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4 | ReplicaInbox.lambda$appendWork$4 | 0.011382 | Unresolved | `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` |
| 1.4 | LeaderAppendFlow.lambda$append$0 | 0.007598 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` |

Sum check: 1351634 ns = 1351634 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 2.954 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | Time outside observed methods | 0.788421 | Unresolved | `UNOBSERVED` |
| 1.1 | JRaft task creation / result callback | 0.766191 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | Publish request to Disruptor | 0.660132 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | Remaining byte encoding work (shared method) | 0.449442 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.112996 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | Serialize request fields | 0.101413 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | Remaining JRaft lane submission | 0.048622 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |
| 1.1 | NodeImpl.lambda$apply$6 | 0.017438 | Unresolved | `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.009685 | Unresolved | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

Sum check: 2954340 ns = 2954340 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.000 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|

Sum check: 0 ns = 0 ns.

## HYPERRAFT 3.1  Account computation — 1.883 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | Compute account result / change set | 1.830795 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | Read computed result | 0.035135 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1 | Remaining account execution work | 0.011613 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.005019 | Unresolved | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |

Sum check: 1882562 ns = 1882562 ns.

## JRAFT 3.1  Account computation — 2.958 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | AccountComputation.lambda$prepare$0 | 2.508370 | Unresolved | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | Compute account result / change set | 0.419068 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | Remaining account execution work | 0.020608 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | Read computed result | 0.010290 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 2958336 ns = 2958336 ns.

## HYPERRAFT 4.1  Account state installation — 1.284 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Install shared account history | 1.258445 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Remaining account state installation | 0.013555 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Add receipt | 0.003663 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Add outbox event | 0.002925 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1 | Copy outbox history | 0.002080 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | Copy receipt history | 0.001907 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Remaining account execution work | 0.001740 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1284315 ns = 1284315 ns.

## JRAFT 4.1  Account state installation — 0.691 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Add receipt | 0.334133 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Install shared account history | 0.281764 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Remaining account state installation | 0.030812 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Copy receipt history | 0.013262 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Add outbox event | 0.011044 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1 | Remaining account execution work | 0.010561 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | Copy outbox history | 0.009691 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

Sum check: 691267 ns = 691267 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 2.023 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.714288 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | Remaining result encoding | 0.225197 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | Remaining result encoding and retention | 0.029763 | Compute / codec | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | Time outside observed methods | 0.018813 | Unresolved | `UNOBSERVED` |
| 5.1 | Serialize result fields | 0.015729 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Remaining byte encoding work (shared method) | 0.013121 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Remaining account execution work | 0.003529 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | GroupWrites.lambda$receipt$1 | 0.002564 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$1` |

Sum check: 2023004 ns = 2023004 ns.

## HYPERRAFT 5.2  Apply marker to progress and notice publication — 0.277 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2 | Time outside observed methods | 0.276839 | Unresolved | `UNOBSERVED` |

Sum check: 276839 ns = 276839 ns.

## HYPERRAFT 5.3  Notice publication to consumption, including wakeup — 0.140 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.3 | Cross-thread operations / handoff, internals unknown | 0.139867 | Thread handoff | `UNOBSERVED` |

Sum check: 139867 ns = 139867 ns.

## HYPERRAFT 5.4  Notice consumption to success decision — 0.042 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.4 | Validate result, term and deadline | 0.035001 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | Consume notices and expired receipts | 0.004215 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | GroupWrites.lambda$drain$3 | 0.001566 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$drain$3` |
| 5.4 | Consume notice | 0.001174 | Thread handoff | `io.hyperraft.server.write.WriteNotice.consumed` |

Sum check: 41956 ns = 41956 ns.

## HYPERRAFT 5.5  Success decision to delivery start — 3.228 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.5 | Decrement client inflight metric | 1.328067 | Memory work | `io.hyperraft.observability.metric.ClientObservation.inflightReleased` |
| 5.5 | Validate result, term and deadline | 0.789532 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | Remove receipt and return credit | 0.471647 | Memory work | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | Create task capturing current result | 0.321584 | Memory work | `io.hyperraft.server.write.WriteReceipt.delivery` |
| 5.5 | Unregister result and return credit | 0.260202 | Memory work | `io.hyperraft.runtime.state.PendingApplyResults.release` |
| 5.5 | Consume notices and expired receipts | 0.011327 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | Remaining result and notice closure | 0.010564 | Memory work | `io.hyperraft.server.write.WriteReceipt.close` |
| 5.5 | Clear result state and unregister | 0.010524 | Memory work | `io.hyperraft.runtime.state.WriteApplication.close` |
| 5.5 | Dispatch result and caller continuation | 0.006379 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | Remaining delivery callback execution | 0.005852 | Thread handoff | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.5 | Decrement count with zero floor | 0.004329 | Compute / codec | `io.hyperraft.observability.metric.ClientObservation.lambda$inflightReleased$0` |
| 5.5 | Time outside observed methods | 0.003042 | Unresolved | `UNOBSERVED` |
| 5.5 | Copy result bytes | 0.002642 | Memory work | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5 | Close notice and remove queued reference | 0.000983 | Memory work | `io.hyperraft.server.write.WriteNotice.close` |
| 5.5 | Detach local notice subscription | 0.000852 | Memory work | `io.hyperraft.runtime.state.ApplyResultNotification.close` |

Sum check: 3227526 ns = 3227526 ns.

## HYPERRAFT 5.6  Delivery and decode to caller completion — 20.414 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.6 | Remaining decode and caller Future propagation | 14.441764 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` |
| 5.6 | Remaining result decoding | 2.064829 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | Capture completion time and terminal object | 0.969745 | Memory work | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.6 | Record outcome count and latency | 0.917147 | Memory work | `io.hyperraft.observability.metric.ClientObservation.completed` |
| 5.6 | Map write status to metric category | 0.889990 | Compute / codec | `io.hyperraft.server.write.WriteCompletionTracker.result` |
| 5.6 | AccountCodec.lambda$decodeResult$5 | 0.865706 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.6 | Remaining metric and server Future propagation | 0.214156 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` |
| 5.6 | Deserialize result fields | 0.022422 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.6 | Remaining byte decoding work (shared method) | 0.014624 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | Remaining delivery callback execution | 0.013735 | Thread handoff | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |

Sum check: 20414118 ns = 20414118 ns.

## JRAFT 5.1  After installation to apply marker / callback — 3.186 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | Remaining result encoding | 1.961960 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | AccountCodec.lambda$encodeResult$4 | 0.439751 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | Capture completion time and terminal object | 0.286685 | Memory work | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.1 | AccountCodec.lambda$decodeResult$5 | 0.162935 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.1 | Remaining result decoding | 0.148464 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | Remaining state-machine progression | 0.078465 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | Serialize result fields | 0.023469 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Remaining byte encoding work (shared method) | 0.019160 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Deserialize result fields | 0.018393 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | Remaining byte decoding work (shared method) | 0.016117 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | Remaining account execution work | 0.010609 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | JraftAccountLane.lambda$submit$0 | 0.010217 | Unresolved | `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` |
| 5.1 | JraftAccountReplica.lambda$append$0 | 0.009382 | Unresolved | `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` |

Sum check: 3185607 ns = 3185607 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 7.081 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Remaining storage / replication preparation | 3.350372 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | Build append storage task | 2.291706 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | Register replication work | 0.813439 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | Enqueue storage work and signal consumer | 0.594462 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | Remaining storage ticket / enqueue work | 0.014125 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | Remaining admission checks / work | 0.009829 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 6.1 | LeaderAppendFlow.lambda$persist$1 | 0.004252 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |
| 6.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003119 | Unresolved | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |

Sum check: 7081304 ns = 7081304 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 4.337 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Index / cache / disk publication | 4.155204 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | Validate requests and build log task | 0.095610 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | Time outside observed methods | 0.074530 | Unresolved | `UNOBSERVED` |
| 6.1 | LogManagerImpl.lambda$appendEntries$4 | 0.007357 | Unresolved | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |
| 6.1 | Check indexes and log conflicts | 0.004701 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 4337402 ns = 4337402 ns.

## HYPERRAFT 7.1  Leader log storage call — 1.943 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | Remaining open / replace / close work | 0.608079 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | FileChannel force call | 0.595023 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | Remaining log segment append work | 0.251662 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | FileChannel write call | 0.181428 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | Time outside observed methods | 0.092607 | Unresolved | `UNOBSERVED` |
| 7.1 | Encode log record | 0.072903 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | FileLogStorage.lambda$new$1 | 0.054190 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 7.1 | FileLogStorage.lambda$new$0 | 0.032708 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 7.1 | Remaining log storage work | 0.032645 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | Encode / save durable metadata | 0.018298 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | Remaining durable state publication | 0.003115 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1942658 ns = 1942658 ns.

## JRAFT 7.1  Leader log storage call — 1.408 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | RocksDB write including native internals | 1.235136 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1 | Encode and add entries to WriteBatch | 0.066820 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | Remaining write-batch preparation | 0.042376 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | RocksDBLogStorage.lambda$appendEntries$1 | 0.037669 | Unresolved | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` |
| 7.1 | Remaining RocksDB append preparation | 0.017368 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | Time outside observed methods | 0.008677 | Unresolved | `UNOBSERVED` |

Sum check: 1408046 ns = 1408046 ns.

## HYPERRAFT 8.1  First send to follower receive — 3.223 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 3.223148 | Thread handoff | `UNOBSERVED` |

Sum check: 3223148 ns = 3223148 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.260 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2 | Cross-thread operations / handoff, internals unknown | 0.260191 | Thread handoff | `UNOBSERVED` |

Sum check: 260191 ns = 260191 ns.

## HYPERRAFT 8.3  Follower log persistence — 1.111 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3 | Remaining open / replace / close work | 0.370076 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | FileChannel force call | 0.366541 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | Time outside observed methods | 0.094991 | Unresolved | `UNOBSERVED` |
| 8.3 | Remaining log segment append work | 0.090469 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | FileChannel write call | 0.087678 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | Encode / save durable metadata | 0.034592 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | FileLogStorage.lambda$new$0 | 0.031869 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 8.3 | FileLogStorage.lambda$new$1 | 0.027174 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 8.3 | Encode log record | 0.005679 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | Remaining durable state publication | 0.002313 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1111382 ns = 1111382 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.244 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4 | Cross-thread operations / handoff, internals unknown | 0.244164 | Thread handoff | `UNOBSERVED` |

Sum check: 244164 ns = 244164 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 0.541 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5 | Cross-thread operations / handoff, internals unknown | 0.540943 | Thread handoff | `UNOBSERVED` |

Sum check: 540943 ns = 540943 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 9.612 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 9.612271 | Thread handoff | `UNOBSERVED` |

Sum check: 9612271 ns = 9612271 ns.

## HYPERRAFT 9.1  Accepted to first send — 9.186 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Remaining storage / replication preparation | 3.822271 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | Build append storage task | 2.291706 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | Remaining replication scheduling work | 1.118999 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | Register replication work | 0.813439 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | Enqueue storage work and signal consumer | 0.594462 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | Prepare peer replication request | 0.514155 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | Remaining storage ticket / enqueue work | 0.014125 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | Remaining admission checks / work | 0.009829 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 9.1 | LeaderAppendFlow.lambda$persist$1 | 0.004252 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |
| 9.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003119 | Unresolved | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |

Sum check: 9186357 ns = 9186357 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 5.380 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 5.379828 | Thread handoff | `UNOBSERVED` |

Sum check: 5379828 ns = 5379828 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.134 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Advance commit position | 0.131410 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | Time outside observed methods | 0.002137 | Unresolved | `UNOBSERVED` |

Sum check: 133547 ns = 133547 ns.

## JRAFT 9.1  Accepted to first send — 3.888 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Index / cache / disk publication | 3.815725 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | Validate requests and build log task | 0.067897 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | Check indexes and log conflicts | 0.004701 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

Sum check: 3888323 ns = 3888323 ns.

## JRAFT 9.2  First send to ACK (position 8) — 9.612 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 9.612271 | Thread handoff | `UNOBSERVED` |

Sum check: 9612271 ns = 9612271 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.051 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Time outside observed methods | 0.050925 | Unresolved | `UNOBSERVED` |

Sum check: 50925 ns = 50925 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 0.207 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1 | Enqueue storage work and signal consumer | 0.126187 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | Remaining storage ticket / enqueue work | 0.054568 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | Advance commit position | 0.019258 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | Build commit storage task | 0.006559 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |

Sum check: 206572 ns = 206572 ns.

## HYPERRAFT 11.1  Commit position persistence — 1.804 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1 | Remaining open / replace / close work | 0.961338 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | FileChannel force call | 0.672394 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | FileChannel write call | 0.082605 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | FileLogStorage.lambda$new$0 | 0.036623 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 11.1 | FileLogStorage.lambda$new$1 | 0.030857 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 11.1 | Encode / save durable metadata | 0.009250 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005903 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 11.1 | Remaining commit record update | 0.003555 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | Remaining durable state publication | 0.001868 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1804393 ns = 1804393 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 0.207 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Enqueue storage work and signal consumer | 0.126187 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | Remaining storage ticket / enqueue work | 0.054568 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | Advance commit position | 0.019258 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | Build commit storage task | 0.006559 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |

Sum check: 206572 ns = 206572 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 1.804 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2 | Remaining open / replace / close work | 0.961338 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | FileChannel force call | 0.672394 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | FileChannel write call | 0.082605 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | FileLogStorage.lambda$new$0 | 0.036623 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 12.2 | FileLogStorage.lambda$new$1 | 0.030857 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 12.2 | Encode / save durable metadata | 0.009250 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005903 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 12.2 | Remaining commit record update | 0.003555 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | Remaining durable state publication | 0.001868 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1804393 ns = 1804393 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.122 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3 | Time outside observed methods | 0.120020 | Unresolved | `UNOBSERVED` |
| 12.3 | LeaderReplicationFlow.lambda$advanceCommit$7 | 0.001779 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` |

Sum check: 121799 ns = 121799 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 2.517 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4 | Time outside observed methods | 1.352722 | Unresolved | `UNOBSERVED` |
| 12.4 | Remaining byte decoding work (shared method) | 1.133736 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | AccountCodec.lambda$decode$3 | 0.015752 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.4 | Deserialize request fields | 0.009997 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | Remaining account execution work | 0.005155 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 2517362 ns = 2517362 ns.

## JRAFT 12.1  Commit to account computation — 3.256 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Remaining byte decoding work (shared method) | 1.835211 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | Time outside observed methods | 0.893786 | Unresolved | `UNOBSERVED` |
| 12.1 | Remaining state-machine progression | 0.477296 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | AccountCodec.lambda$decode$3 | 0.033343 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.1 | Deserialize request fields | 0.012197 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | Remaining account execution work | 0.003935 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 3255768 ns = 3255768 ns.
