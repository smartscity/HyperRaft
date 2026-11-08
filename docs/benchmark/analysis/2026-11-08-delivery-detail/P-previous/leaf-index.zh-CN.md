# 最细观测区间完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 15.144 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | 准入方法未观测的内部工作 | 9.466155 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | 生产写入准入的其余工作 | 2.521614 | 内存操作 | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | 未被方法探针覆盖的时间 | 1.261173 | 未定位 | `UNOBSERVED` |
| 1.1 | 客户端提交入口的其余工作 | 1.045962 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | 编码字节的其余工作（共用方法） | 0.830876 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | 写出请求字段 | 0.018532 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：15144312 ns = 15144312 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.319 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2 | 把请求发布到有界队列 | 0.301761 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | 准入方法未观测的内部工作 | 0.017202 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |

加总校验：318963 ns = 318963 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 2.047 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3 | 跨线程操作与交接，内部未知 | 2.046967 | 线程交接 | `UNOBSERVED` |

加总校验：2046967 ns = 2046967 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 0.528 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4 | 检查请求与接纳的其余工作 | 0.227715 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | 取出后整理并创建处理对象 | 0.221699 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | 分配索引、创建日志并绑定请求 | 0.056365 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | 未被方法探针覆盖的时间 | 0.011354 | 未定位 | `UNOBSERVED` |
| 1.4 | 交给接纳处理器的其余工作 | 0.011123 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

加总校验：528256 ns = 528256 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 2.881 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | JRaft 任务构建与结果回调 | 0.768296 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | 未被方法探针覆盖的时间 | 0.730885 | 未定位 | `UNOBSERVED` |
| 1.1 | 向 Disruptor 发布请求 | 0.658763 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | 编码字节的其余工作（共用方法） | 0.531770 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | 写出请求字段 | 0.133072 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | JRaft 提交适配器的其余工作 | 0.058111 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：2880897 ns = 2880897 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.000 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|

加总校验：0 ns = 0 ns.

## HYPERRAFT 3.1  账户计算 — 0.440 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | 计算账户结果、构建变更集合 | 0.366892 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | 账户执行入口的其余工作 | 0.064151 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | 读取计算结果 | 0.009115 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：440158 ns = 440158 ns.

## JRAFT 3.1  账户计算 — 1.384 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | 计算账户结果、构建变更集合 | 1.328809 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | 账户执行入口的其余工作 | 0.042751 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | 读取计算结果 | 0.012016 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：1383576 ns = 1383576 ns.

## HYPERRAFT 4.1  账户状态安装 — 27.345 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 加入账户回执 | 26.472879 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 安装账户状态的其余工作 | 0.501560 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 安装共享历史记录 | 0.303421 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 创建回执历史副本 | 0.040568 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 创建事件历史副本 | 0.009743 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | 账户执行入口的其余工作 | 0.009257 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | 加入账户事件 | 0.007872 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：27345300 ns = 27345300 ns.

## JRAFT 4.1  账户状态安装 — 2.062 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 加入账户回执 | 0.975755 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 安装账户状态的其余工作 | 0.636093 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 安装共享历史记录 | 0.353182 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 账户执行入口的其余工作 | 0.058190 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | 创建回执历史副本 | 0.016570 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 创建事件历史副本 | 0.011894 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | 加入账户事件 | 0.009898 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：2061582 ns = 2061582 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.602 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | 编码字节的其余工作（共用方法） | 0.364110 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 结果编码的其余工作 | 0.148392 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | 未被方法探针覆盖的时间 | 0.037966 | 未定位 | `UNOBSERVED` |
| 5.1 | 结果编码与保存的其余工作 | 0.024754 | 计算 / 编码 | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | 写出结果字段 | 0.015858 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 账户执行入口的其余工作 | 0.010805 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：601885 ns = 601885 ns.

## HYPERRAFT 5.2  执行标记至发布进度与通知 — 0.128 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2 | 未被方法探针覆盖的时间 | 0.127616 | 未定位 | `UNOBSERVED` |

加总校验：127616 ns = 127616 ns.

## HYPERRAFT 5.3  通知发布至消费开始（含唤醒） — 0.317 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.3 | 跨线程操作与交接，内部未知 | 0.316770 | 线程交接 | `UNOBSERVED` |

加总校验：316770 ns = 316770 ns.

## HYPERRAFT 5.4  消费通知至成功判断 — 0.038 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.4 | 核对结果、任期与截止时间 | 0.033206 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | 消费通知与到期收条 | 0.004076 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | 消费本次通知 | 0.000986 | 线程交接 | `io.hyperraft.server.write.WriteNotice.consumed` |

加总校验：38268 ns = 38268 ns.

## HYPERRAFT 5.5  成功判断至开始派发 — 4.291 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.5 | 移除收条并归还额度 | 4.161912 | 内存操作 | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | 核对结果、任期与截止时间 | 0.095297 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | 派发结果及调用方回调 | 0.016075 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | 消费通知与到期收条 | 0.012331 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | 未被方法探针覆盖的时间 | 0.003832 | 未定位 | `UNOBSERVED` |
| 5.5 | 复制结果字节 | 0.002044 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.bytes` |

加总校验：4291491 ns = 4291491 ns.

## HYPERRAFT 5.6  派发、解码至调用方完成 — 4.586 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.6 | 派发结果及调用方回调 | 2.947695 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.6 | 解码字节的其余工作（共用方法） | 0.840804 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | 结果解码的其余工作 | 0.777992 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | 读入结果字段 | 0.019760 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

加总校验：4586251 ns = 4586251 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 1.556 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | 编码字节的其余工作（共用方法） | 0.544867 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 状态机推进的其余工作 | 0.363810 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | 结果解码的其余工作 | 0.203863 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | 结果编码的其余工作 | 0.201748 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | 解码字节的其余工作（共用方法） | 0.173141 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | 写出结果字段 | 0.033008 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 读入结果字段 | 0.022039 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | 账户执行入口的其余工作 | 0.013538 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1556014 ns = 1556014 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 7.986 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 准备存储及复制的其余工作 | 3.119096 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | 构建日志存储任务 | 1.857724 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | 登记可复制日志 | 1.720929 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | 放入存储队列并通知消费者 | 0.853204 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | 安排复制的其余工作 | 0.273117 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1 | 创建存储票据与入队的其余工作 | 0.097997 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | 准备对端复制请求 | 0.053642 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1 | 检查请求与接纳的其余工作 | 0.010100 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：7985809 ns = 7985809 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.576 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 分配索引、内存登记与磁盘发布 | 2.770071 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | 未被方法探针覆盖的时间 | 0.662480 | 未定位 | `UNOBSERVED` |
| 6.1 | 请求检查与日志任务构建 | 0.139183 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | 检查索引及日志冲突 | 0.004506 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3576240 ns = 3576240 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 4.506 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | 调用 force 等待持久化 | 2.517948 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | 调用 FileChannel 写入 | 0.873925 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | 打开文件、替换与关闭等其余工作 | 0.444712 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | 写日志段的其余工作 | 0.432260 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | 日志存储调用的其余工作 | 0.134752 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | 未被方法探针覆盖的时间 | 0.067156 | 未定位 | `UNOBSERVED` |
| 7.1 | 编码与保存持久化元数据 | 0.015548 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | 编码日志记录 | 0.015095 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | 发布持久化状态的其余工作 | 0.004283 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4505679 ns = 4505679 ns.

## JRAFT 7.1  Leader 日志存储调用 — 0.706 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | RocksDB 写调用（含 native 内部） | 0.501704 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1 | 组织写批次的其余工作 | 0.093170 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | 编码日志并加入 WriteBatch | 0.077336 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | 组织 RocksDB 写入的其余工作 | 0.022276 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | 未被方法探针覆盖的时间 | 0.011145 | 未定位 | `UNOBSERVED` |

加总校验：705631 ns = 705631 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 1.581 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 1.580947 | 线程交接 | `UNOBSERVED` |

加总校验：1580947 ns = 1580947 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.352 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2 | 跨线程操作与交接，内部未知 | 0.351666 | 线程交接 | `UNOBSERVED` |

加总校验：351666 ns = 351666 ns.

## HYPERRAFT 8.3  对端日志持久化 — 3.419 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3 | 调用 force 等待持久化 | 2.037942 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | 打开文件、替换与关闭等其余工作 | 1.003474 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | 写日志段的其余工作 | 0.144025 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | 未被方法探针覆盖的时间 | 0.107267 | 未定位 | `UNOBSERVED` |
| 8.3 | 调用 FileChannel 写入 | 0.090764 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | 编码与保存持久化元数据 | 0.019849 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | 编码日志记录 | 0.013642 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | 发布持久化状态的其余工作 | 0.002292 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：3419255 ns = 3419255 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.448 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4 | 跨线程操作与交接，内部未知 | 0.447858 | 线程交接 | `UNOBSERVED` |

加总校验：447858 ns = 447858 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 1.286 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5 | 跨线程操作与交接，内部未知 | 1.285957 | 线程交接 | `UNOBSERVED` |

加总校验：1285957 ns = 1285957 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 7.650 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 7.650486 | 线程交接 | `UNOBSERVED` |

加总校验：7650486 ns = 7650486 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 7.774 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 准备存储及复制的其余工作 | 3.119096 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | 构建日志存储任务 | 1.857724 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | 登记可复制日志 | 1.720929 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | 放入存储队列并通知消费者 | 0.853204 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | 创建存储票据与入队的其余工作 | 0.097997 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | 安排复制的其余工作 | 0.061188 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | 准备对端复制请求 | 0.053642 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | 检查请求与接纳的其余工作 | 0.010100 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：7773880 ns = 7773880 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 7.086 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 7.085683 | 线程交接 | `UNOBSERVED` |

加总校验：7085683 ns = 7085683 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.231 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 推进提交位置 | 0.229032 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | 未被方法探针覆盖的时间 | 0.002079 | 未定位 | `UNOBSERVED` |

加总校验：231111 ns = 231111 ns.

## JRAFT 9.1  接纳至首次发送 — 5.111 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 分配索引、内存登记与磁盘发布 | 2.770071 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | 未被方法探针覆盖的时间 | 2.197618 | 未定位 | `UNOBSERVED` |
| 9.1 | 请求检查与日志任务构建 | 0.139183 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | 检查索引及日志冲突 | 0.004506 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：5111378 ns = 5111378 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 7.650 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 7.650486 | 线程交接 | `UNOBSERVED` |

加总校验：7650486 ns = 7650486 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.054 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 未被方法探针覆盖的时间 | 0.054046 | 未定位 | `UNOBSERVED` |

加总校验：54046 ns = 54046 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.262 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1 | 未被方法探针覆盖的时间 | 0.191538 | 未定位 | `UNOBSERVED` |
| 10.1 | 推进提交位置 | 0.034023 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | 放入存储队列并通知消费者 | 0.019478 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | 构建提交位置存储任务 | 0.010182 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1 | 创建存储票据与入队的其余工作 | 0.004914 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | 取出后整理并创建处理对象 | 0.002054 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：262189 ns = 262189 ns.

## HYPERRAFT 11.1  提交位置持久化 — 0.795 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1 | 调用 force 等待持久化 | 0.364125 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | 打开文件、替换与关闭等其余工作 | 0.359185 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | 调用 FileChannel 写入 | 0.052710 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | 编码与保存持久化元数据 | 0.007857 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | 未被方法探针覆盖的时间 | 0.006213 | 未定位 | `UNOBSERVED` |
| 11.1 | 更新提交记录的其余工作 | 0.003179 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | 发布持久化状态的其余工作 | 0.001835 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：795104 ns = 795104 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.262 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 未被方法探针覆盖的时间 | 0.191538 | 未定位 | `UNOBSERVED` |
| 12.1 | 推进提交位置 | 0.034023 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | 放入存储队列并通知消费者 | 0.019478 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | 构建提交位置存储任务 | 0.010182 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1 | 创建存储票据与入队的其余工作 | 0.004914 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | 取出后整理并创建处理对象 | 0.002054 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：262189 ns = 262189 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 0.795 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2 | 调用 force 等待持久化 | 0.364125 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | 打开文件、替换与关闭等其余工作 | 0.359185 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | 调用 FileChannel 写入 | 0.052710 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | 编码与保存持久化元数据 | 0.007857 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | 未被方法探针覆盖的时间 | 0.006213 | 未定位 | `UNOBSERVED` |
| 12.2 | 更新提交记录的其余工作 | 0.003179 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | 发布持久化状态的其余工作 | 0.001835 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：795104 ns = 795104 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.109 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3 | 未被方法探针覆盖的时间 | 0.109474 | 未定位 | `UNOBSERVED` |

加总校验：109474 ns = 109474 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 2.230 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4 | 解码字节的其余工作（共用方法） | 1.178698 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | 未被方法探针覆盖的时间 | 1.032723 | 未定位 | `UNOBSERVED` |
| 12.4 | 读入请求字段 | 0.014855 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | 账户执行入口的其余工作 | 0.003922 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：2230198 ns = 2230198 ns.

## JRAFT 12.1  提交至账户计算开始 — 1.256 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 状态机推进的其余工作 | 0.498243 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | 解码字节的其余工作（共用方法） | 0.469541 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | 未被方法探针覆盖的时间 | 0.270367 | 未定位 | `UNOBSERVED` |
| 12.1 | 读入请求字段 | 0.013136 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | 账户执行入口的其余工作 | 0.004797 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1256084 ns = 1256084 ns.
