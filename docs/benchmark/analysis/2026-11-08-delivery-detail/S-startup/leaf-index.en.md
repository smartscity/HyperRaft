# Complete measured leaf index

Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.

## HYPERRAFT 1.1  Caller preparation to ingress — 16.512 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | Time outside observed methods | 5.755975 | Unresolved | `UNOBSERVED` |
| 1.1 | Remaining validation and receipt factory call | 4.454465 | Memory work | `io.hyperraft.server.write.GroupWrites.accept` |
| 1.1 | Remaining receipt construction and append call | 3.879416 | Memory work | `io.hyperraft.server.write.GroupWrites.receipt` |
| 1.1 | Remaining byte encoding work (shared method) | 1.325715 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | Unobserved work inside admission | 0.601444 | Memory work | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | Remaining production write admission | 0.159188 | Memory work | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | Remaining client submission work | 0.147115 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | GroupWrites.lambda$receipt$2 | 0.097612 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.025462 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | Acquire credit, create result and register | 0.022267 | Memory work | `io.hyperraft.runtime.state.PendingApplyResults.reserve` |
| 1.1 | Serialize request fields | 0.017836 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | Remaining local result reservation entry | 0.017546 | Memory work | `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` |
| 1.1 | GroupWrites.lambda$accept$0 | 0.005328 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$accept$0` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.002498 | Unresolved | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

Sum check: 16511867 ns = 16511867 ns.

## HYPERRAFT 1.2  Ingress to queue publication — 0.319 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.2 | Publish request to bounded queue | 0.302543 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | GroupWrites.lambda$receipt$2 | 0.016812 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |

Sum check: 319355 ns = 319355 ns.

## HYPERRAFT 1.3  Publication entry to drain completion (mixed) — 2.341 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.3 | Cross-thread operations / handoff, internals unknown | 2.340541 | Thread handoff | `UNOBSERVED` |

Sum check: 2340541 ns = 2340541 ns.

## HYPERRAFT 1.4  Extraction to completed reservation — 3.389 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.4 | Remaining admission checks / work | 1.294944 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | Finish extraction and create handler | 1.155784 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | LeaderAppendFlow.lambda$append$0 | 0.744960 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` |
| 1.4 | Reserve indexes and bind requests | 0.145422 | Memory work | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | Time outside observed methods | 0.025567 | Unresolved | `UNOBSERVED` |
| 1.4 | Remaining append-handler dispatch work | 0.014166 | Thread handoff | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4 | ReplicaInbox.lambda$appendWork$4 | 0.008569 | Unresolved | `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` |

Sum check: 3389412 ns = 3389412 ns.

## JRAFT 1.1  Caller to Disruptor publication-return boundary — 6.165 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 1.1 | Time outside observed methods | 3.058317 | Unresolved | `UNOBSERVED` |
| 1.1 | Publish request to Disruptor | 1.478671 | Thread handoff | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | JRaft task creation / result callback | 0.802074 | Memory work | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | Remaining byte encoding work (shared method) | 0.578944 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.086727 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | Serialize request fields | 0.076907 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | Remaining JRaft lane submission | 0.053209 | Thread handoff | `io.hyperraft.benchmark.JraftAccountLane.submit` |
| 1.1 | NodeImpl.lambda$apply$6 | 0.018590 | Unresolved | `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.011272 | Unresolved | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

Sum check: 6164711 ns = 6164711 ns.

## JRAFT 1.2  Publication-return boundary to log manager — 0.000 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|

Sum check: 0 ns = 0 ns.

## HYPERRAFT 3.1  Account computation — 1.126 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | Compute account result / change set | 1.058623 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | Remaining account execution work | 0.037365 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.019482 | Unresolved | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | Read computed result | 0.010186 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 1125656 ns = 1125656 ns.

## JRAFT 3.1  Account computation — 1.709 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 3.1 | Remaining account execution work | 1.390144 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | Compute account result / change set | 0.298053 | Compute / codec | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.012392 | Unresolved | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | Read computed result | 0.008126 | Memory work | `io.hyperraft.benchmark.account.AccountComputation.result` |

Sum check: 1708715 ns = 1708715 ns.

## HYPERRAFT 4.1  Account state installation — 3.452 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Remaining account state installation | 1.905959 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Install shared account history | 0.753612 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Add receipt | 0.746596 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Copy receipt history | 0.013806 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Copy outbox history | 0.013247 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | Remaining account execution work | 0.010112 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | Add outbox event | 0.008258 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 3451590 ns = 3451590 ns.

## JRAFT 4.1  Account state installation — 1.186 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 4.1 | Remaining account state installation | 0.497983 | Memory work | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | Add receipt | 0.351674 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | Install shared account history | 0.282038 | Memory work | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | Remaining account execution work | 0.017988 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | Copy receipt history | 0.014320 | Memory work | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | Copy outbox history | 0.010887 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | Add outbox event | 0.010869 | Memory work | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

Sum check: 1185759 ns = 1185759 ns.

## HYPERRAFT 5.1  After installation to apply marker / callback — 2.470 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.215275 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | Remaining result encoding | 1.076564 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | Serialize result fields | 0.051680 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Remaining result encoding and retention | 0.049332 | Compute / codec | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | Time outside observed methods | 0.048248 | Unresolved | `UNOBSERVED` |
| 5.1 | Remaining byte encoding work (shared method) | 0.014740 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Remaining account execution work | 0.011472 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | GroupWrites.lambda$receipt$1 | 0.002407 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$receipt$1` |

Sum check: 2469718 ns = 2469718 ns.

## HYPERRAFT 5.2  Apply marker to progress and notice publication — 0.783 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.2 | Time outside observed methods | 0.782640 | Unresolved | `UNOBSERVED` |

Sum check: 782640 ns = 782640 ns.

## HYPERRAFT 5.3  Notice publication to consumption, including wakeup — 0.613 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.3 | Cross-thread operations / handoff, internals unknown | 0.612961 | Thread handoff | `UNOBSERVED` |

Sum check: 612961 ns = 612961 ns.

## HYPERRAFT 5.4  Notice consumption to success decision — 0.056 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.4 | Validate result, term and deadline | 0.047939 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | Consume notices and expired receipts | 0.005324 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | GroupWrites.lambda$drain$3 | 0.001492 | Unresolved | `io.hyperraft.server.write.GroupWrites.lambda$drain$3` |
| 5.4 | Consume notice | 0.000904 | Thread handoff | `io.hyperraft.server.write.WriteNotice.consumed` |

Sum check: 55659 ns = 55659 ns.

## HYPERRAFT 5.5  Success decision to delivery start — 1.022 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.5 | Create task capturing current result | 0.442116 | Memory work | `io.hyperraft.server.write.WriteReceipt.delivery` |
| 5.5 | Validate result, term and deadline | 0.336068 | Memory work | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | Remove receipt and return credit | 0.110781 | Memory work | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | Remaining result and notice closure | 0.038171 | Memory work | `io.hyperraft.server.write.WriteReceipt.close` |
| 5.5 | Unregister result and return credit | 0.032764 | Memory work | `io.hyperraft.runtime.state.PendingApplyResults.release` |
| 5.5 | Decrement client inflight metric | 0.016156 | Memory work | `io.hyperraft.observability.metric.ClientObservation.inflightReleased` |
| 5.5 | Consume notices and expired receipts | 0.010876 | Thread handoff | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | Clear result state and unregister | 0.010027 | Memory work | `io.hyperraft.runtime.state.WriteApplication.close` |
| 5.5 | Remaining delivery callback execution | 0.007439 | Thread handoff | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.5 | Dispatch result and caller continuation | 0.007168 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | Decrement count with zero floor | 0.003586 | Compute / codec | `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` |
| 5.5 | Time outside observed methods | 0.002688 | Unresolved | `UNOBSERVED` |
| 5.5 | Copy result bytes | 0.002549 | Memory work | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5 | Close notice and remove queued reference | 0.000839 | Memory work | `io.hyperraft.server.write.WriteNotice.close` |
| 5.5 | Detach local notice subscription | 0.000831 | Memory work | `io.hyperraft.runtime.state.ApplyResultNotification.close` |

Sum check: 1022059 ns = 1022059 ns.

## HYPERRAFT 5.6  Delivery and decode to caller completion — 2.225 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.6 | Capture completion time and terminal object | 1.231413 | Memory work | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.6 | Remaining result decoding | 0.422316 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | Remaining metric and server Future propagation | 0.243917 | Thread handoff | `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` |
| 5.6 | AccountCodec.lambda$decodeResult$5 | 0.190945 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.6 | Deserialize result fields | 0.047793 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.6 | Remaining decode and caller Future propagation | 0.040335 | Thread handoff | `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` |
| 5.6 | Record outcome count and latency | 0.022488 | Memory work | `io.hyperraft.observability.metric.ClientObservation.completed` |
| 5.6 | Remaining byte decoding work (shared method) | 0.012509 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | Remaining delivery callback execution | 0.011673 | Thread handoff | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.6 | Map write status to metric category | 0.001795 | Compute / codec | `io.hyperraft.server.write.WriteCompletionTracker.result` |

Sum check: 2225184 ns = 2225184 ns.

## JRAFT 5.1  After installation to apply marker / callback — 4.272 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.284912 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | Capture completion time and terminal object | 0.977999 | Memory work | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.1 | Remaining result decoding | 0.707845 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | AccountCodec.lambda$decodeResult$5 | 0.577850 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.1 | Remaining state-machine progression | 0.413102 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | Remaining result encoding | 0.171291 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | Serialize result fields | 0.035032 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | Remaining byte decoding work (shared method) | 0.026503 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | Remaining byte encoding work (shared method) | 0.023462 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | Deserialize result fields | 0.021121 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | Remaining account execution work | 0.011811 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | JraftAccountLane.lambda$submit$0 | 0.011621 | Unresolved | `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` |
| 5.1 | JraftAccountReplica.lambda$append$0 | 0.009029 | Unresolved | `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` |

Sum check: 4271578 ns = 4271578 ns.

## HYPERRAFT 6.1  Accepted to storage start (preparation / handoff) — 10.952 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Build append storage task | 3.892582 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | Remaining storage / replication preparation | 3.633193 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | Register replication work | 1.872876 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | Enqueue storage work and signal consumer | 1.365752 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | Prepare peer replication request | 0.110111 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1 | Remaining replication scheduling work | 0.047771 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1 | Remaining storage ticket / enqueue work | 0.011928 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | Remaining admission checks / work | 0.010729 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 6.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003481 | Unresolved | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |
| 6.1 | LeaderAppendFlow.lambda$persist$1 | 0.003341 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |

Sum check: 10951764 ns = 10951764 ns.

## JRAFT 6.1  Accepted to storage start (preparation / handoff) — 5.025 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 6.1 | Index / cache / disk publication | 4.433102 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | Time outside observed methods | 0.474919 | Unresolved | `UNOBSERVED` |
| 6.1 | Validate requests and build log task | 0.106847 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | Check indexes and log conflicts | 0.005462 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |
| 6.1 | LogManagerImpl.lambda$appendEntries$4 | 0.004575 | Unresolved | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |

Sum check: 5024905 ns = 5024905 ns.

## HYPERRAFT 7.1  Leader log storage call — 1.650 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | FileChannel force call | 0.519091 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | FileChannel write call | 0.447659 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | Remaining open / replace / close work | 0.331574 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | Remaining log segment append work | 0.168851 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | FileLogStorage.lambda$new$0 | 0.058581 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 7.1 | Time outside observed methods | 0.044714 | Unresolved | `UNOBSERVED` |
| 7.1 | Remaining log storage work | 0.027276 | Disk call | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | FileLogStorage.lambda$new$1 | 0.023529 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 7.1 | Encode log record | 0.013136 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | Encode / save durable metadata | 0.012455 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | Remaining durable state publication | 0.003251 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1650117 ns = 1650117 ns.

## JRAFT 7.1  Leader log storage call — 1.280 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 7.1 | RocksDB write including native internals | 1.136661 | Disk call | `org.rocksdb.RocksDB.write` |
| 7.1 | Encode and add entries to WriteBatch | 0.050949 | Compute / codec | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | Remaining write-batch preparation | 0.039117 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | RocksDBLogStorage.lambda$appendEntries$1 | 0.029051 | Unresolved | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` |
| 7.1 | Remaining RocksDB append preparation | 0.016846 | Memory work | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | Time outside observed methods | 0.007818 | Unresolved | `UNOBSERVED` |

Sum check: 1280442 ns = 1280442 ns.

## HYPERRAFT 8.1  First send to follower receive — 3.732 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 3.731523 | Thread handoff | `UNOBSERVED` |

Sum check: 3731523 ns = 3731523 ns.

## HYPERRAFT 8.2  Follower receive to storage start — 0.171 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.2 | Cross-thread operations / handoff, internals unknown | 0.170776 | Thread handoff | `UNOBSERVED` |

Sum check: 170776 ns = 170776 ns.

## HYPERRAFT 8.3  Follower log persistence — 1.677 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.3 | FileChannel force call | 0.984790 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | Remaining open / replace / close work | 0.369075 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | Remaining log segment append work | 0.089765 | Disk call | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | Time outside observed methods | 0.075800 | Unresolved | `UNOBSERVED` |
| 8.3 | FileChannel write call | 0.067088 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | FileLogStorage.lambda$new$1 | 0.045014 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 8.3 | FileLogStorage.lambda$new$0 | 0.025907 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 8.3 | Encode log record | 0.008843 | Compute / codec | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | Encode / save durable metadata | 0.008288 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | Remaining durable state publication | 0.002300 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 1676870 ns = 1676870 ns.

## HYPERRAFT 8.4  Follower persistence to ACK send — 0.073 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.4 | Cross-thread operations / handoff, internals unknown | 0.072826 | Thread handoff | `UNOBSERVED` |

Sum check: 72826 ns = 72826 ns.

## HYPERRAFT 8.5  ACK return to leader consumption — 1.129 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.5 | Cross-thread operations / handoff, internals unknown | 1.129221 | Thread handoff | `UNOBSERVED` |

Sum check: 1129221 ns = 1129221 ns.

## JRAFT 8.1  Whole replication RTT; ACK peer unknown — 9.457 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 8.1 | Cross-thread operations / handoff, internals unknown | 9.457239 | Thread handoff | `UNOBSERVED` |

Sum check: 9457239 ns = 9457239 ns.

## HYPERRAFT 9.1  Accepted to first send — 10.975 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Build append storage task | 3.892582 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | Remaining storage / replication preparation | 3.633193 | Thread handoff | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | Register replication work | 1.872876 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | Enqueue storage work and signal consumer | 1.365752 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | Prepare peer replication request | 0.125345 | Network path | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | Remaining replication scheduling work | 0.055704 | Network path | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | Remaining storage ticket / enqueue work | 0.011928 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | Remaining admission checks / work | 0.010729 | Memory work | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 9.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003481 | Unresolved | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |
| 9.1 | LeaderAppendFlow.lambda$persist$1 | 0.003341 | Unresolved | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |

Sum check: 10974931 ns = 10974931 ns.

## HYPERRAFT 9.2  First send to ACK (position 8) — 6.781 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 6.781216 | Thread handoff | `UNOBSERVED` |

Sum check: 6781216 ns = 6781216 ns.

## HYPERRAFT 9.3  ACK to commit dispatch — 0.173 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Advance commit position | 0.171170 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | Time outside observed methods | 0.002187 | Unresolved | `UNOBSERVED` |

Sum check: 173357 ns = 173357 ns.

## JRAFT 9.1  Accepted to first send — 7.945 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.1 | Index / cache / disk publication | 4.433102 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | Time outside observed methods | 3.395300 | Unresolved | `UNOBSERVED` |
| 9.1 | Validate requests and build log task | 0.106847 | Memory work | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | Check indexes and log conflicts | 0.005462 | Memory work | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |
| 9.1 | LogManagerImpl.lambda$appendEntries$4 | 0.004575 | Unresolved | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |

Sum check: 7945286 ns = 7945286 ns.

## JRAFT 9.2  First send to ACK (position 8) — 9.457 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.2 | Cross-thread operations / handoff, internals unknown | 9.457239 | Thread handoff | `UNOBSERVED` |

Sum check: 9457239 ns = 9457239 ns.

## JRAFT 9.3  ACK to commit dispatch — 0.060 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 9.3 | Time outside observed methods | 0.060181 | Unresolved | `UNOBSERVED` |

Sum check: 60181 ns = 60181 ns.

## HYPERRAFT 10.1  Commit work preparation and handoff — 1.131 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 10.1 | Enqueue storage work and signal consumer | 0.801310 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | Time outside observed methods | 0.284924 | Unresolved | `UNOBSERVED` |
| 10.1 | Advance commit position | 0.024621 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | Build commit storage task | 0.011358 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1 | Remaining storage ticket / enqueue work | 0.005209 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | Finish extraction and create handler | 0.001999 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 10.1 | OrderedStorageQueue.lambda$canCommit$0 | 0.001079 | Unresolved | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` |

Sum check: 1130500 ns = 1130500 ns.

## HYPERRAFT 11.1  Commit position persistence — 0.818 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 11.1 | FileChannel force call | 0.429523 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | Remaining open / replace / close work | 0.220012 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | FileChannel write call | 0.078548 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | FileLogStorage.lambda$new$0 | 0.037457 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 11.1 | FileLogStorage.lambda$new$1 | 0.024504 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 11.1 | Encode / save durable metadata | 0.016556 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005612 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 11.1 | Remaining commit record update | 0.003310 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | Remaining durable state publication | 0.002018 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 817540 ns = 817540 ns.

## HYPERRAFT 12.1  Commit preparation / handoff (position 10) — 1.131 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Enqueue storage work and signal consumer | 0.801310 | Thread handoff | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | Time outside observed methods | 0.284924 | Unresolved | `UNOBSERVED` |
| 12.1 | Advance commit position | 0.024621 | Memory work | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | Build commit storage task | 0.011358 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1 | Remaining storage ticket / enqueue work | 0.005209 | Memory work | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | Finish extraction and create handler | 0.001999 | Memory work | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 12.1 | OrderedStorageQueue.lambda$canCommit$0 | 0.001079 | Unresolved | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` |

Sum check: 1130500 ns = 1130500 ns.

## HYPERRAFT 12.2  Commit persistence (position 11) — 0.818 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.2 | FileChannel force call | 0.429523 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | Remaining open / replace / close work | 0.220012 | Disk call | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | FileChannel write call | 0.078548 | Disk call | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | FileLogStorage.lambda$new$0 | 0.037457 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 12.2 | FileLogStorage.lambda$new$1 | 0.024504 | Unresolved | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 12.2 | Encode / save durable metadata | 0.016556 | Disk call | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005612 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 12.2 | Remaining commit record update | 0.003310 | Disk call | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | Remaining durable state publication | 0.002018 | Disk call | `io.hyperraft.storage.log.FileLogStorage.publish` |

Sum check: 817540 ns = 817540 ns.

## HYPERRAFT 12.3  Durability to protocol-thread acknowledgement — 0.039 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.3 | Time outside observed methods | 0.038232 | Unresolved | `UNOBSERVED` |
| 12.3 | LeaderReplicationFlow.lambda$advanceCommit$7 | 0.001236 | Unresolved | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` |

Sum check: 39468 ns = 39468 ns.

## HYPERRAFT 12.4  Protocol acknowledgement to account computation — 1.427 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.4 | Remaining byte decoding work (shared method) | 0.890337 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | Time outside observed methods | 0.497799 | Unresolved | `UNOBSERVED` |
| 12.4 | AccountCodec.lambda$decode$3 | 0.020833 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.4 | Deserialize request fields | 0.012143 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | Remaining account execution work | 0.005442 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1426554 ns = 1426554 ns.

## JRAFT 12.1  Commit to account computation — 1.569 ms

| Parent | Work | Self wall ms | Resource | Method |
|---|---|---:|---|---|
| 12.1 | Remaining state-machine progression | 0.965251 | Thread handoff | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | Remaining byte decoding work (shared method) | 0.407738 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | Time outside observed methods | 0.148350 | Unresolved | `UNOBSERVED` |
| 12.1 | AccountCodec.lambda$decode$3 | 0.032724 | Unresolved | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.1 | Deserialize request fields | 0.010757 | Compute / codec | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | Remaining account execution work | 0.004090 | Compute / codec | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

Sum check: 1568910 ns = 1568910 ns.
