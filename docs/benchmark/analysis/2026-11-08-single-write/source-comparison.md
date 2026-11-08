# Source evidence / 源码与计时边界

Measured HyperRaft source: `5cceb5653b446a96eac6b451aebba746727639b5`.
Production modules are unchanged from `c3dd7f1` / successful run 42446672268.
Pinned JRaft: 1.4.1, native RocksDB adapter with sync/syncMeta enabled.
The matching local 1.4.1 sources JAR was inspected; the measured binary hashes
are in the execution receipt. Source paths establish mechanisms, not exclusive
causal shares of wall-clock latency.

## 1 / 6: admission and storage handoff / 准入与存储交接

- [AdmissionStageAgent](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/AdmissionStageAgent.java): SERVER_SUBMIT is ReplicaAgent.append entry; MAILBOX_OFFER is AppendMailbox.offer **entry**; MAILBOX_DRAIN is drain **exit**. Therefore the offer→drain interval includes queue operations as well as residence; it is not an exclusive scheduler-wait measurement. 中文：入队标记在方法入口，不能写成“入队已完成”；1.994 ms 是入口队列相关区间，并非独占等待。
- [ReplicaInbox](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java): extraction updates observations and creates an Appends work item; the owner invokes the batch handler after extraction. [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) checks term/role/Apply health, reserves log identities, then emits RESERVED. 中文：取出后至 RESERVED 仍有当前请求自己的处理；这些方法内部的冷加载/CPU/阻塞份额未独立计时。
- The same LeaderAppendFlow prepares replication, emits SUBMITTED, prepares byte accounting/callbacks and calls storage.submitAppend. SUBMITTED is **not** the actual storage-queue enqueue entry. The new offline detail uses STORAGE_ENQUEUE_APPEND entry/exit from the existing agent to distinguish this work. 中文：不能把 SUBMITTED 之后的全部时间都说成工作线程排队。
- [JraftStageAgent](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/JraftStageAgent.java) emits ACCEPT at LogManagerImpl.appendEntries entry. JRaft index/memory/disk-queue work follows that marker, so H/J position 1 endpoints differ. Native [LogManagerImpl 1.4.1](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java) owns those stages and its disk Disruptor.

## 7 / 11: persistence / 持久化

- [FileLogStorage.append and commit](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java): append first calls segments.append, then publishes DurableLogMetadata containing the new lastIndex; commit publishes the new commitIndex separately.
- [LogSegment.append](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java): writes encoded bytes then force(channel, false). [DurableLogMetadata.save](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/DurableLogMetadata.java) calls AtomicStorageFile.replace.
- [AtomicStorageFile.replace](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java): write temporary file → force temporary file → atomic rename → force directory. 中文：当前正常单条 append 是日志同步、元数据临时文件同步、目录同步；随后 commit 又有元数据与目录同步。这里是现有恢复承诺的一部分，不能为省耗时直接删除。
- Native [RocksDBLogStorage 1.4.1](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/RocksDBLogStorage.java), appendEntries/executeBatch: builds a WriteBatch and db.write(writeOptions, batch); writeOptions.sync is configured true. Native physical fsync count is not measured. 中文：只能说它调用同步 RocksDB 写批次，不能把一个 Java 调用等同一次物理同步。
- [BallotBox.commitAt 1.4.1](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java): advances lastCommittedIndex after quorum and invokes waiter.onCommitted. There is no H-equivalent independent commitIndex-file write on that dispatch path. This does not remove JRaft log/election durability.

## 8 / 9 / 12: replication and Apply / 复制与 Apply

- H LeaderAppendFlow prepares accepted-memory replication, submits local storage, then sendAppend; it does not wait for local completion to start sending. This sample's timestamps confirm overlap. 中文：旧“必须先落盘才能发送”的说法不适用于当前代码。
- H SENT is recorded after publication; J SEND is at DefaultRaftClientService.appendEntries entry. Some local publication work moves across this boundary. Neither phase 8 nor its outbound component is pure link RTT.
- H ACK identity comes from a same-owner PeerReplicationProbe match, then peer/request identity binds delivery, inbox admission and handler stages. J AccountStage ACK lacks peer identity. Both J follower full I/O calls are available; the selected ACK path remains UNKNOWN.
- [ReplicaStorage.complete](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) runs the completion callback on the owner after storage finishes. H COMMIT_DURABLE→COMMITTED measures this pickup; COMMITTED→COMPUTE measures Apply handoff plus preparation, not pure queue residence.
- J COMMIT_READY is FSMCallerImpl.onCommitted entry, before its commit event is consumed. J phase 12 is that call to business compute, with no separately observed commit-position disk task.

## 3 / 4 / 5: business and success / 业务与成功回执

Both engines use the same AccountStateMachine and SHARED history. COMPUTE and
INSTALL are wall-clock spans; they are not exclusive CPU times.
[HyperRaftNormalLane.poll](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java)
checks original term, committed/applied positions and matching receipt, encodes/
decodes and completes the result. [JraftAccountStateMachine](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java)
completes its encoded result in the FSM path. 中文：第 5 项比较的是这两个基准适配器，不能推广成所有客户端的固有差距。

## Qualification / 实验资格

[NormalSingleWriteCase](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalSingleWriteCase.java)
has no warmup/preload. [SingleWriteReadiness](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/SingleWriteReadiness.java)
requires 500 ms stable, converged, empty-business state. Verification after the
timed result waits for native Apply task finalization and preserves the same
leader/term and exactly one-index increment. Both the precondition and final
history checks are required. No initialization force crossing issuance is present
in the accepted diagnostic cohort. Heartbeats and first-use runtime work remain.
