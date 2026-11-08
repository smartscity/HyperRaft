# Source and evidence map / 源码与证据索引

Measured source: `e1c5c8b7f5d69e4fcc61cb6f75dfe3c8f4284a2a`. File links refer to this unchanged production snapshot or its benchmark observers.

| Position | Responsibility | Source |
|---|---|---|
| 1 | 取出请求后创建处理对象 / Handler creation after extraction | [ReplicaInbox.java](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java#L315) |
| 1 | 索引预留 / Index reservation | [LeaderLogReservations.java](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderLogReservations.java#L1) |
| 3 / 4 | 计算与安装边界 / Computation and installation boundaries | [AccountStateMachine.java](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java#L80) |
| 5 | 结果轮询及编解码 / Result polling and codecs | [HyperRaftNormalLane.java](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java#L65) |
| 6 / 9 | 准备、存储提交及复制 / Preparation, storage submission and replication | [LeaderAppendFlow.java](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java#L60) |
| 7 | 日志持久化 / Log persistence | [FileLogStorage.java](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java#L124) |
| 7 / 11 | 临时文件 force、替换及目录 force / Temporary-file force, replacement and directory force | [AtomicStorageFile.java](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java#L75) |
| 9 / 12 | 复制及提交任务 / Replication and commit tasks | [LeaderReplicationFlow.java](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L300) |
| all | 探针目标列表 / Probe allowlist | [AtomicWriteStageAgent.java](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/AtomicWriteStageAgent.java#L25) |
| all | 线程身份和 JFR 导出 / Thread identity and JFR export | [BenchmarkRecording.java](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkRecording.java#L117) |
| all | 父子区间算法 / Parent-child reduction | [normal_atomic_analysis.py](../../../../scripts/benchmark/normal_atomic_analysis.py#L1) |

JRaft is the actual pinned `com.alipay.sofa:jraft-core:1.4.1` binary, with RocksDB JNI. Its exact JAR digest and JVM parameters are in the [receipt](../../evidence/2026-11-08-atomic-write/receipt.json). Observed methods include `NodeImpl.apply/executeApplyingTasks`, `LogManagerImpl.appendEntries`, `RocksDBLogStorage.appendEntries/executeBatch/addDataBatch`, `RocksDB.write`, `Replicator.sendEntries`, `FSMCallerImpl.doCommitted`. No substitute engine or mock was timed.

JRaft 使用实际 1.4.1 二进制；完整调用表记录这些方法的线程 ID、起止、CPU。它们不是 H 同名阶段的严格等价方法。J ACK 对端和 native 写入内部细分未覆盖，报告明确保留 UNKNOWN。

The same-thread class-loading evidence is a measured event overlap, not a measured decomposition of class-loader internals or Byte Buddy transformation cost. No cross-run latency subtraction is treated as a causal effect.
