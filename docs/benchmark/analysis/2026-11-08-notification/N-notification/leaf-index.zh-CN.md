# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 19.606 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 保留收条与截止时间 | 12.746891 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1.2 | 生产写入准入的其余工作 | 2.775050 | 内存操作 | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1.3 | 未被方法探针覆盖的时间 | 2.238015 | 未定位 | `UNOBSERVED` |
| 1.1.4 | 客户端提交入口的其余工作 | 0.948345 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.5 | 编码字节的其余工作（共用方法） | 0.872322 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.6 | 写出请求字段 | 0.025377 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：19606000 ns = 19606000 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.628 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 0.559038 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 保留收条与截止时间 | 0.068892 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |

加总校验：627930 ns = 627930 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 3.214 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 3.213800 | 线程交接 | `UNOBSERVED` |

加总校验：3213800 ns = 3213800 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 0.506 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 检查请求与接纳的其余工作 | 0.228488 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | 取出后整理并创建处理对象 | 0.178204 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | 分配索引、创建日志并绑定请求 | 0.069203 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | 未被方法探针覆盖的时间 | 0.016214 | 未定位 | `UNOBSERVED` |
| 1.4.5 | 交给接纳处理器的其余工作 | 0.014331 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

加总校验：506440 ns = 506440 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 2.723 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 未被方法探针覆盖的时间 | 0.863460 | 未定位 | `UNOBSERVED` |
| 1.1.2 | JRaft 任务构建与结果回调 | 0.746617 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.3 | 编码字节的其余工作（共用方法） | 0.591668 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 向 Disruptor 发布请求 | 0.396879 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | 写出请求字段 | 0.070754 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.054050 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：2723428 ns = 2723428 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.136 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 请求检查与日志任务构建 | 0.086388 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 1.2.2 | 未被方法探针覆盖的时间 | 0.049132 | 未定位 | `UNOBSERVED` |

加总校验：135520 ns = 135520 ns.

## HYPERRAFT 3.1  账户计算 — 0.031 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 0.025648 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 读取计算结果 | 0.004146 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | 账户执行入口的其余工作 | 0.001652 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：31446 ns = 31446 ns.

## JRAFT 3.1  账户计算 — 2.497 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 2.452856 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 账户执行入口的其余工作 | 0.031406 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | 读取计算结果 | 0.012859 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：2497121 ns = 2497121 ns.

## HYPERRAFT 4.1  账户状态安装 — 3.829 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 2.182834 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 安装共享历史记录 | 1.628282 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | 加入账户事件 | 0.004837 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.4 | 创建事件历史副本 | 0.004696 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.5 | 加入账户回执 | 0.003816 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | 创建回执历史副本 | 0.003005 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | 账户执行入口的其余工作 | 0.001672 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：3829142 ns = 3829142 ns.

## JRAFT 4.1  账户状态安装 — 2.920 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 加入账户事件 | 1.629896 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.2 | 安装账户状态的其余工作 | 0.505089 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | 加入账户回执 | 0.440994 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | 安装共享历史记录 | 0.293294 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.5 | 创建回执历史副本 | 0.018578 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | 账户执行入口的其余工作 | 0.018437 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | 创建事件历史副本 | 0.013470 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

加总校验：2919758 ns = 2919758 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.657 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 编码字节的其余工作（共用方法） | 0.392401 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | 结果编码的其余工作 | 0.177554 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.3 | 结果编码与保存的其余工作 | 0.037114 | 计算 / 编码 | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1.4 | 未被方法探针覆盖的时间 | 0.022925 | 未定位 | `UNOBSERVED` |
| 5.1.5 | 写出结果字段 | 0.021021 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.6 | 账户执行入口的其余工作 | 0.006399 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：657414 ns = 657414 ns.

## HYPERRAFT 5.2  执行标记至发布进度与通知 — 0.114 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 未被方法探针覆盖的时间 | 0.114189 | 未定位 | `UNOBSERVED` |

加总校验：114189 ns = 114189 ns.

## HYPERRAFT 5.3  通知发布至消费开始（含唤醒） — 0.139 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.3.1 | 跨线程操作与交接，内部未知 | 0.139116 | 线程交接 | `UNOBSERVED` |

加总校验：139116 ns = 139116 ns.

## HYPERRAFT 5.4  消费通知至成功判断 — 0.045 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.4.1 | 核对结果、任期与截止时间 | 0.037686 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4.2 | 消费通知与到期收条 | 0.004657 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4.3 | 消费本次通知 | 0.002313 | 线程交接 | `io.hyperraft.server.write.WriteNotice.consumed` |

加总校验：44656 ns = 44656 ns.

## HYPERRAFT 5.5  成功判断至开始派发 — 1.665 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.5.1 | 移除收条并归还额度 | 1.520532 | 内存操作 | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5.2 | 核对结果、任期与截止时间 | 0.102192 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5.3 | 派发结果及调用方回调 | 0.019729 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5.4 | 消费通知与到期收条 | 0.014421 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5.5 | 复制结果字节 | 0.004396 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5.6 | 未被方法探针覆盖的时间 | 0.003686 | 未定位 | `UNOBSERVED` |

加总校验：1664956 ns = 1664956 ns.

## HYPERRAFT 5.6  派发、解码至调用方完成 — 1.350 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.6.1 | 派发结果及调用方回调 | 0.963097 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.6.2 | 解码字节的其余工作（共用方法） | 0.199986 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6.3 | 结果解码的其余工作 | 0.167478 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6.4 | 读入结果字段 | 0.019789 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

加总校验：1350350 ns = 1350350 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 1.845 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 编码字节的其余工作（共用方法） | 0.510056 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | 结果编码的其余工作 | 0.459481 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.3 | 状态机推进的其余工作 | 0.406463 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.4 | 解码字节的其余工作（共用方法） | 0.207658 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.5 | 结果解码的其余工作 | 0.183161 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | 写出结果字段 | 0.046108 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | 读入结果字段 | 0.022944 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.8 | 账户执行入口的其余工作 | 0.009304 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1845175 ns = 1845175 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 10.409 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 构建日志存储任务 | 4.229435 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.2 | 准备存储及复制的其余工作 | 3.991341 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | 放入存储队列并通知消费者 | 1.415086 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.4 | 登记可复制日志 | 0.701479 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.5 | 安排复制的其余工作 | 0.045899 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | 创建存储票据与入队的其余工作 | 0.015493 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.7 | 检查请求与接纳的其余工作 | 0.010155 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：10408888 ns = 10408888 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.522 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 2.948771 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 未被方法探针覆盖的时间 | 0.418241 | 未定位 | `UNOBSERVED` |
| 6.1.3 | 请求检查与日志任务构建 | 0.148279 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | 检查索引及日志冲突 | 0.006240 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3521531 ns = 3521531 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 3.446 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 调用 force 等待持久化 | 1.941265 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | 打开文件、替换与关闭等其余工作 | 1.000212 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | 写日志段的其余工作 | 0.217201 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | 调用 FileChannel 写入 | 0.128541 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.087740 | 未定位 | `UNOBSERVED` |
| 7.1.6 | 日志存储调用的其余工作 | 0.033529 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.7 | 编码日志记录 | 0.024777 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.8 | 编码与保存持久化元数据 | 0.008973 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | 发布持久化状态的其余工作 | 0.004146 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：3446384 ns = 3446384 ns.

## JRAFT 7.1  Leader 日志存储调用 — 2.780 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 2.577831 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 组织写批次的其余工作 | 0.098066 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | 编码日志并加入 WriteBatch | 0.072096 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | 组织 RocksDB 写入的其余工作 | 0.022043 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.009674 | 未定位 | `UNOBSERVED` |

加总校验：2779710 ns = 2779710 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 1.492 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 1.491900 | 线程交接 | `UNOBSERVED` |

加总校验：1491900 ns = 1491900 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.378 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.378451 | 线程交接 | `UNOBSERVED` |

加总校验：378451 ns = 378451 ns.

## HYPERRAFT 8.3  对端日志持久化 — 2.146 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 1.426413 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 0.430367 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 写日志段的其余工作 | 0.104255 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.4 | 调用 FileChannel 写入 | 0.086368 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | 未被方法探针覆盖的时间 | 0.076203 | 未定位 | `UNOBSERVED` |
| 8.3.6 | 编码日志记录 | 0.012068 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 编码与保存持久化元数据 | 0.007151 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | 发布持久化状态的其余工作 | 0.003294 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2146119 ns = 2146119 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.112 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.111504 | 线程交接 | `UNOBSERVED` |

加总校验：111504 ns = 111504 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 3.835 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 3.835181 | 线程交接 | `UNOBSERVED` |

加总校验：3835181 ns = 3835181 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 8.216 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 8.216439 | 线程交接 | `UNOBSERVED` |

加总校验：8216439 ns = 8216439 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 10.845 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 构建日志存储任务 | 4.229435 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.2 | 准备存储及复制的其余工作 | 3.991341 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | 放入存储队列并通知消费者 | 1.415086 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.4 | 登记可复制日志 | 0.701479 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.5 | 安排复制的其余工作 | 0.292693 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | 准备对端复制请求 | 0.188850 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | 创建存储票据与入队的其余工作 | 0.015493 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.010155 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：10844532 ns = 10844532 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 7.963 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 7.963155 | 线程交接 | `UNOBSERVED` |

加总校验：7963155 ns = 7963155 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.167 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.157103 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.009524 | 未定位 | `UNOBSERVED` |

加总校验：166627 ns = 166627 ns.

## JRAFT 9.1  接纳至首次发送 — 4.498 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 分配索引、内存登记与磁盘发布 | 2.948771 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | 未被方法探针覆盖的时间 | 1.394618 | 未定位 | `UNOBSERVED` |
| 9.1.3 | 请求检查与日志任务构建 | 0.148279 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | 检查索引及日志冲突 | 0.006240 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：4497908 ns = 4497908 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 8.216 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 8.216439 | 线程交接 | `UNOBSERVED` |

加总校验：8216439 ns = 8216439 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.044 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.044025 | 未定位 | `UNOBSERVED` |

加总校验：44025 ns = 44025 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.784 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 放入存储队列并通知消费者 | 0.692035 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.2 | 未被方法探针覆盖的时间 | 0.059949 | 未定位 | `UNOBSERVED` |
| 10.1.3 | 构建提交位置存储任务 | 0.011607 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.4 | 推进提交位置 | 0.010366 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.5 | 创建存储票据与入队的其余工作 | 0.009814 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：783771 ns = 783771 ns.

## HYPERRAFT 11.1  提交位置持久化 — 1.414 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 0.736050 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 0.617655 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.039278 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 编码与保存持久化元数据 | 0.007191 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | 未被方法探针覆盖的时间 | 0.005979 | 未定位 | `UNOBSERVED` |
| 11.1.6 | 更新提交记录的其余工作 | 0.004736 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.003005 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1413894 ns = 1413894 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.784 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 放入存储队列并通知消费者 | 0.692035 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.2 | 未被方法探针覆盖的时间 | 0.059949 | 未定位 | `UNOBSERVED` |
| 12.1.3 | 构建提交位置存储任务 | 0.011607 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.4 | 推进提交位置 | 0.010366 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.5 | 创建存储票据与入队的其余工作 | 0.009814 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：783771 ns = 783771 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 1.414 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 0.736050 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 0.617655 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.039278 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 编码与保存持久化元数据 | 0.007191 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | 未被方法探针覆盖的时间 | 0.005979 | 未定位 | `UNOBSERVED` |
| 12.2.6 | 更新提交记录的其余工作 | 0.004736 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.003005 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1413894 ns = 1413894 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.055 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.055132 | 未定位 | `UNOBSERVED` |

加总校验：55132 ns = 55132 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 6.203 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 解码字节的其余工作（共用方法） | 5.034376 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | 未被方法探针覆盖的时间 | 1.158055 | 未定位 | `UNOBSERVED` |
| 12.4.3 | 读入请求字段 | 0.008513 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | 账户执行入口的其余工作 | 0.002294 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：6203238 ns = 6203238 ns.

## JRAFT 12.1  提交至账户计算开始 — 1.421 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 解码字节的其余工作（共用方法） | 0.628552 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | 状态机推进的其余工作 | 0.538539 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.222009 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.025898 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.006209 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1421207 ns = 1421207 ns.
