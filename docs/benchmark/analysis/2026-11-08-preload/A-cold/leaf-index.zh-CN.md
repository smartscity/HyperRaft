# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 5.073 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 未被方法探针覆盖的时间 | 2.512838 | 未定位 | `UNOBSERVED` |
| 1.1.2 | 客户端提交入口的其余工作 | 1.297827 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.3 | 请求编码的其余工作 | 1.232154 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 写出请求字段 | 0.029916 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：5072735 ns = 5072735 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 2.251 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 2.129742 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 客户端提交入口的其余工作 | 0.121407 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

加总校验：2251149 ns = 2251149 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 1.913 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 1.912766 | 线程交接 | `UNOBSERVED` |

加总校验：1912766 ns = 1912766 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 22.436 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 取出后整理并创建处理对象 | 18.836830 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.2 | 分配索引、创建日志并绑定请求 | 2.180116 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.3 | 检查请求与接纳的其余工作 | 1.297586 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.4 | 交给接纳处理器的其余工作 | 0.088145 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4.5 | 未被方法探针覆盖的时间 | 0.033714 | 未定位 | `UNOBSERVED` |

加总校验：22436391 ns = 22436391 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 4.712 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | JRaft 任务构建与结果回调 | 1.834601 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | 请求编码的其余工作 | 1.142546 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | 未被方法探针覆盖的时间 | 1.096323 | 未定位 | `UNOBSERVED` |
| 1.1.4 | 向 Disruptor 发布请求 | 0.500145 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | 写出请求字段 | 0.076503 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.061926 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：4712044 ns = 4712044 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.156 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 请求检查与日志任务构建 | 0.078627 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 1.2.2 | 未被方法探针覆盖的时间 | 0.077672 | 未定位 | `UNOBSERVED` |

加总校验：156299 ns = 156299 ns.

## HYPERRAFT 3.1  账户计算 — 28.090 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 账户执行入口的其余工作 | 23.234334 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | 计算账户结果、构建变更集合 | 4.813169 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | 读取计算结果 | 0.042680 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：28090183 ns = 28090183 ns.

## JRAFT 3.1  账户计算 — 18.786 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 账户执行入口的其余工作 | 13.006391 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | 计算账户结果、构建变更集合 | 4.471214 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | 读取计算结果 | 1.308023 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：18785628 ns = 18785628 ns.

## HYPERRAFT 4.1  账户状态安装 — 0.234 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 0.195265 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 安装共享历史记录 | 0.017744 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | 加入账户事件 | 0.006231 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.4 | 加入账户回执 | 0.004448 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.5 | 创建事件历史副本 | 0.003938 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.6 | 创建回执历史副本 | 0.003396 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | 账户执行入口的其余工作 | 0.002544 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：233566 ns = 233566 ns.

## JRAFT 4.1  账户状态安装 — 2.609 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 加入账户回执 | 1.610622 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.2 | 安装账户状态的其余工作 | 0.561571 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | 安装共享历史记录 | 0.344003 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | 账户执行入口的其余工作 | 0.034575 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.5 | 创建回执历史副本 | 0.022262 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | 创建事件历史副本 | 0.020708 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | 加入账户事件 | 0.015038 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：2608779 ns = 2608779 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.073 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 账户执行入口的其余工作 | 0.063489 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.2 | 未被方法探针覆盖的时间 | 0.009037 | 未定位 | `UNOBSERVED` |

加总校验：72526 ns = 72526 ns.

## HYPERRAFT 5.2  执行完成至客户端观察到结果 — 7.978 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 检查完成状态、取回结果 | 5.369830 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | 请求编码的其余工作 | 0.921363 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | 结果编码的其余工作 | 0.563845 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | 请求解码的其余工作 | 0.406520 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | 结果解码的其余工作 | 0.387034 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | 读入结果字段 | 0.203270 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.7 | 未被方法探针覆盖的时间 | 0.076072 | 未定位 | `UNOBSERVED` |
| 5.2.8 | 写出结果字段 | 0.038582 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.9 | 查找账户回执 | 0.011732 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

加总校验：7978248 ns = 7978248 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 2.251 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 请求编码的其余工作 | 0.811857 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | 状态机推进的其余工作 | 0.502350 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.3 | 结果编码的其余工作 | 0.310231 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.4 | 请求解码的其余工作 | 0.308737 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.5 | 结果解码的其余工作 | 0.229188 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | 写出结果字段 | 0.036819 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | 账户执行入口的其余工作 | 0.026129 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.8 | 读入结果字段 | 0.025929 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

加总校验：2251240 ns = 2251240 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 7.793 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 准备存储及复制的其余工作 | 2.875627 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | 构建日志存储任务 | 1.897187 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.3 | 登记可复制日志 | 1.812549 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | 放入存储队列并通知消费者 | 0.705288 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | 准备对端复制请求 | 0.334325 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.6 | 安排复制的其余工作 | 0.132375 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.7 | 创建存储票据与入队的其余工作 | 0.018766 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | 检查请求与接纳的其余工作 | 0.016401 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：7792518 ns = 7792518 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.711 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 3.287989 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 未被方法探针覆盖的时间 | 0.271050 | 未定位 | `UNOBSERVED` |
| 6.1.3 | 请求检查与日志任务构建 | 0.134742 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | 检查索引及日志冲突 | 0.017222 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3711003 ns = 3711003 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 5.981 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 调用 force 等待持久化 | 2.648162 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | 打开文件、替换与关闭等其余工作 | 1.640497 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | 调用 FileChannel 写入 | 0.764731 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.4 | 写日志段的其余工作 | 0.457284 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.5 | 发布持久化状态的其余工作 | 0.272339 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |
| 7.1.6 | 编码日志记录 | 0.092834 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.7 | 未被方法探针覆盖的时间 | 0.055123 | 未定位 | `UNOBSERVED` |
| 7.1.8 | 日志存储调用的其余工作 | 0.033232 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.9 | 编码与保存持久化元数据 | 0.017142 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |

加总校验：5981344 ns = 5981344 ns.

## JRAFT 7.1  Leader 日志存储调用 — 1.550 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 1.181526 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 组织写批次的其余工作 | 0.223920 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | 编码日志并加入 WriteBatch | 0.058359 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | 组织 RocksDB 写入的其余工作 | 0.058167 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.028084 | 未定位 | `UNOBSERVED` |

加总校验：1550056 ns = 1550056 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 4.865 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 4.865156 | 线程交接 | `UNOBSERVED` |

加总校验：4865156 ns = 4865156 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.286 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.285702 | 线程交接 | `UNOBSERVED` |

加总校验：285702 ns = 285702 ns.

## HYPERRAFT 8.3  对端日志持久化 — 2.044 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 1.327132 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 0.403584 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 未被方法探针覆盖的时间 | 0.128128 | 未定位 | `UNOBSERVED` |
| 8.3.4 | 写日志段的其余工作 | 0.083737 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.5 | 调用 FileChannel 写入 | 0.076573 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.6 | 编码日志记录 | 0.011361 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 编码与保存持久化元数据 | 0.009648 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | 发布持久化状态的其余工作 | 0.003888 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2044051 ns = 2044051 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.236 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.235544 | 线程交接 | `UNOBSERVED` |

加总校验：235544 ns = 235544 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 3.799 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 3.799054 | 线程交接 | `UNOBSERVED` |

加总校验：3799054 ns = 3799054 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 6.711 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 6.710993 | 线程交接 | `UNOBSERVED` |

加总校验：6710993 ns = 6710993 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 7.792 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 准备存储及复制的其余工作 | 2.875627 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | 构建日志存储任务 | 1.897187 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.3 | 登记可复制日志 | 1.812549 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | 放入存储队列并通知消费者 | 0.705288 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | 准备对端复制请求 | 0.334325 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.6 | 安排复制的其余工作 | 0.132348 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.7 | 创建存储票据与入队的其余工作 | 0.018766 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.016401 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：7792491 ns = 7792491 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 11.230 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 11.229507 | 线程交接 | `UNOBSERVED` |

加总校验：11229507 ns = 11229507 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.232 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.228256 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.003707 | 未定位 | `UNOBSERVED` |

加总校验：231963 ns = 231963 ns.

## JRAFT 9.1  接纳至首次发送 — 6.802 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 未被方法探针覆盖的时间 | 3.361596 | 未定位 | `UNOBSERVED` |
| 9.1.2 | 分配索引、内存登记与磁盘发布 | 3.287989 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.3 | 请求检查与日志任务构建 | 0.134742 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | 检查索引及日志冲突 | 0.017222 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：6801549 ns = 6801549 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 6.711 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 6.710993 | 线程交接 | `UNOBSERVED` |

加总校验：6710993 ns = 6710993 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.739 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.738651 | 未定位 | `UNOBSERVED` |

加总校验：738651 ns = 738651 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.135 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 构建提交位置存储任务 | 0.078745 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.2 | 放入存储队列并通知消费者 | 0.035106 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | 推进提交位置 | 0.010720 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | 创建存储票据与入队的其余工作 | 0.010268 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：134839 ns = 134839 ns.

## HYPERRAFT 11.1  提交位置持久化 — 1.954 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 1.131516 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 0.758919 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.038252 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 编码与保存持久化元数据 | 0.009908 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | 未被方法探针覆盖的时间 | 0.006231 | 未定位 | `UNOBSERVED` |
| 11.1.6 | 更新提交记录的其余工作 | 0.005782 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.003856 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1954464 ns = 1954464 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.135 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 构建提交位置存储任务 | 0.078745 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.2 | 放入存储队列并通知消费者 | 0.035106 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | 推进提交位置 | 0.010720 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | 创建存储票据与入队的其余工作 | 0.010268 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：134839 ns = 134839 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 1.954 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 1.131516 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 0.758919 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.038252 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 编码与保存持久化元数据 | 0.009908 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | 未被方法探针覆盖的时间 | 0.006231 | 未定位 | `UNOBSERVED` |
| 12.2.6 | 更新提交记录的其余工作 | 0.005782 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.003856 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1954464 ns = 1954464 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.055 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.055127 | 未定位 | `UNOBSERVED` |

加总校验：55127 ns = 55127 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 9.643 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 请求解码的其余工作 | 8.035515 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | 未被方法探针覆盖的时间 | 1.597396 | 未定位 | `UNOBSERVED` |
| 12.4.3 | 读入请求字段 | 0.008456 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | 账户执行入口的其余工作 | 0.002054 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：9643421 ns = 9643421 ns.

## JRAFT 12.1  提交至账户计算开始 — 1.353 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 状态机推进的其余工作 | 0.607095 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | 请求解码的其余工作 | 0.604701 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.116064 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.018765 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.005971 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1352596 ns = 1352596 ns.
