# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 2.488 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 客户端提交入口的其余工作 | 1.035203 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.2 | 未被方法探针覆盖的时间 | 0.858112 | 未定位 | `UNOBSERVED` |
| 1.1.3 | 编码字节的其余工作（共用方法） | 0.572159 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 写出请求字段 | 0.022132 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：2487606 ns = 2487606 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.809 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 0.795358 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 客户端提交入口的其余工作 | 0.013680 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

加总校验：809038 ns = 809038 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 0.829 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 0.828868 | 线程交接 | `UNOBSERVED` |

加总校验：828868 ns = 828868 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 0.515 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 检查请求与接纳的其余工作 | 0.267146 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | 取出后整理并创建处理对象 | 0.183912 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | 分配索引、创建日志并绑定请求 | 0.033049 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | 交给接纳处理器的其余工作 | 0.020541 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4.5 | 未被方法探针覆盖的时间 | 0.010696 | 未定位 | `UNOBSERVED` |

加总校验：515344 ns = 515344 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 2.564 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | JRaft 任务构建与结果回调 | 0.888977 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | 未被方法探针覆盖的时间 | 0.697523 | 未定位 | `UNOBSERVED` |
| 1.1.3 | 编码字节的其余工作（共用方法） | 0.521814 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 向 Disruptor 发布请求 | 0.330790 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | 写出请求字段 | 0.068221 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.056724 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：2564049 ns = 2564049 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.189 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 未被方法探针覆盖的时间 | 0.096754 | 未定位 | `UNOBSERVED` |
| 1.2.2 | 请求检查与日志任务构建 | 0.092307 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

加总校验：189061 ns = 189061 ns.

## HYPERRAFT 3.1  账户计算 — 4.470 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 4.259160 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 读取计算结果 | 0.197002 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | 账户执行入口的其余工作 | 0.013850 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：4470012 ns = 4470012 ns.

## JRAFT 3.1  账户计算 — 2.022 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 1.970149 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 账户执行入口的其余工作 | 0.038227 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | 读取计算结果 | 0.014031 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：2022407 ns = 2022407 ns.

## HYPERRAFT 4.1  账户状态安装 — 2.170 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装共享历史记录 | 2.106171 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.2 | 加入账户事件 | 0.023124 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.3 | 安装账户状态的其余工作 | 0.014411 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.4 | 创建事件历史副本 | 0.013590 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.5 | 账户执行入口的其余工作 | 0.004817 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | 加入账户回执 | 0.003976 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.7 | 创建回执历史副本 | 0.003886 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |

加总校验：2169975 ns = 2169975 ns.

## JRAFT 4.1  账户状态安装 — 1.429 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装共享历史记录 | 0.482976 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.2 | 安装账户状态的其余工作 | 0.448195 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | 加入账户回执 | 0.427653 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | 创建回执历史副本 | 0.023054 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | 账户执行入口的其余工作 | 0.020750 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | 创建事件历史副本 | 0.015413 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | 加入账户事件 | 0.011377 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：1429418 ns = 1429418 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.029 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 未被方法探针覆盖的时间 | 0.015633 | 未定位 | `UNOBSERVED` |
| 5.1.2 | 账户执行入口的其余工作 | 0.013110 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：28743 ns = 28743 ns.

## HYPERRAFT 5.2  执行完成至客户端观察到结果 — 7.534 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 检查完成状态、取回结果 | 5.409195 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | 解码字节的其余工作（共用方法） | 0.607790 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.3 | 写出结果字段 | 0.466881 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.4 | 编码字节的其余工作（共用方法） | 0.411591 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.5 | 未被方法探针覆盖的时间 | 0.301657 | 未定位 | `UNOBSERVED` |
| 5.2.6 | 结果解码的其余工作 | 0.165785 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.7 | 结果编码的其余工作 | 0.142891 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.8 | 读入结果字段 | 0.017677 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | 查找账户回执 | 0.010175 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

加总校验：7533642 ns = 7533642 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 1.906 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 状态机推进的其余工作 | 0.663775 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.2 | 编码字节的其余工作（共用方法） | 0.446994 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.3 | 结果解码的其余工作 | 0.251772 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.4 | 结果编码的其余工作 | 0.181828 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | 解码字节的其余工作（共用方法） | 0.169942 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | 读入结果字段 | 0.138746 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.7 | 写出结果字段 | 0.034270 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | 账户执行入口的其余工作 | 0.018437 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1905764 ns = 1905764 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 4.955 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 准备存储及复制的其余工作 | 1.916680 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | 放入存储队列并通知消费者 | 1.516186 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.3 | 构建日志存储任务 | 0.885662 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.4 | 登记可复制日志 | 0.492860 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.5 | 安排复制的其余工作 | 0.078177 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | 准备对端复制请求 | 0.046278 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.7 | 创建存储票据与入队的其余工作 | 0.011638 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | 检查请求与接纳的其余工作 | 0.007060 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：4954541 ns = 4954541 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.482 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 2.935460 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 未被方法探针覆盖的时间 | 0.427924 | 未定位 | `UNOBSERVED` |
| 6.1.3 | 请求检查与日志任务构建 | 0.111585 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.4 | 检查索引及日志冲突 | 0.007030 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3481999 ns = 3481999 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 5.138 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 调用 force 等待持久化 | 2.262513 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | 写日志段的其余工作 | 1.874666 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.3 | 打开文件、替换与关闭等其余工作 | 0.770882 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.4 | 调用 FileChannel 写入 | 0.138555 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.046469 | 未定位 | `UNOBSERVED` |
| 7.1.6 | 日志存储调用的其余工作 | 0.023065 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.7 | 编码日志记录 | 0.012579 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.8 | 编码与保存持久化元数据 | 0.006379 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | 发布持久化状态的其余工作 | 0.003315 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：5138423 ns = 5138423 ns.

## JRAFT 7.1  Leader 日志存储调用 — 2.050 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 1.845415 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 组织写批次的其余工作 | 0.112596 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.3 | 编码日志并加入 WriteBatch | 0.061231 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.4 | 组织 RocksDB 写入的其余工作 | 0.021622 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.009555 | 未定位 | `UNOBSERVED` |

加总校验：2050419 ns = 2050419 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 0.956 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 0.956337 | 线程交接 | `UNOBSERVED` |

加总校验：956337 ns = 956337 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.266 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.265563 | 线程交接 | `UNOBSERVED` |

加总校验：265563 ns = 265563 ns.

## HYPERRAFT 8.3  对端日志持久化 — 4.308 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 2.075065 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 1.886355 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 写日志段的其余工作 | 0.136512 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.4 | 调用 FileChannel 写入 | 0.122211 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | 未被方法探针覆盖的时间 | 0.065537 | 未定位 | `UNOBSERVED` |
| 8.3.6 | 编码日志记录 | 0.010115 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 编码与保存持久化元数据 | 0.008492 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | 发布持久化状态的其余工作 | 0.003956 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4308243 ns = 4308243 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.137 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.136874 | 线程交接 | `UNOBSERVED` |

加总校验：136874 ns = 136874 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 2.448 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 2.448457 | 线程交接 | `UNOBSERVED` |

加总校验：2448457 ns = 2448457 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 5.160 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 5.159956 | 线程交接 | `UNOBSERVED` |

加总校验：5159956 ns = 5159956 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 4.927 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 准备存储及复制的其余工作 | 1.916680 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | 放入存储队列并通知消费者 | 1.516186 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.3 | 构建日志存储任务 | 0.885662 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.4 | 登记可复制日志 | 0.492860 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.5 | 安排复制的其余工作 | 0.050355 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | 准备对端复制请求 | 0.046278 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | 创建存储票据与入队的其余工作 | 0.011638 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.007060 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：4926719 ns = 4926719 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 8.115 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 8.115474 | 线程交接 | `UNOBSERVED` |

加总校验：8115474 ns = 8115474 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.039 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.037085 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.001742 | 未定位 | `UNOBSERVED` |

加总校验：38827 ns = 38827 ns.

## JRAFT 9.1  接纳至首次发送 — 3.468 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 分配索引、内存登记与磁盘发布 | 2.935460 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | 未被方法探针覆盖的时间 | 0.414334 | 未定位 | `UNOBSERVED` |
| 9.1.3 | 请求检查与日志任务构建 | 0.111585 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | 检查索引及日志冲突 | 0.007030 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3468409 ns = 3468409 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 5.160 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 5.159956 | 线程交接 | `UNOBSERVED` |

加总校验：5159956 ns = 5159956 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.041 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.041231 | 未定位 | `UNOBSERVED` |

加总校验：41231 ns = 41231 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.155 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 未被方法探针覆盖的时间 | 0.090173 | 未定位 | `UNOBSERVED` |
| 10.1.2 | 推进提交位置 | 0.029184 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.3 | 放入存储队列并通知消费者 | 0.019119 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.4 | 构建提交位置存储任务 | 0.010736 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | 创建存储票据与入队的其余工作 | 0.005838 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：155050 ns = 155050 ns.

## HYPERRAFT 11.1  提交位置持久化 — 1.245 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 0.615732 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 0.530386 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.042974 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 更新提交记录的其余工作 | 0.040831 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.5 | 编码与保存持久化元数据 | 0.007461 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.6 | 未被方法探针覆盖的时间 | 0.004567 | 未定位 | `UNOBSERVED` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.003324 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1245275 ns = 1245275 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.155 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 未被方法探针覆盖的时间 | 0.090173 | 未定位 | `UNOBSERVED` |
| 12.1.2 | 推进提交位置 | 0.029184 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.3 | 放入存储队列并通知消费者 | 0.019119 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.4 | 构建提交位置存储任务 | 0.010736 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | 创建存储票据与入队的其余工作 | 0.005838 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：155050 ns = 155050 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 1.245 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 0.615732 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 0.530386 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.042974 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 更新提交记录的其余工作 | 0.040831 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.5 | 编码与保存持久化元数据 | 0.007461 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.6 | 未被方法探针覆盖的时间 | 0.004567 | 未定位 | `UNOBSERVED` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.003324 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1245275 ns = 1245275 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.356 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.355967 | 未定位 | `UNOBSERVED` |

加总校验：355967 ns = 355967 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 7.347 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 解码字节的其余工作（共用方法） | 6.245584 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | 未被方法探针覆盖的时间 | 1.093581 | 未定位 | `UNOBSERVED` |
| 12.4.3 | 读入请求字段 | 0.006159 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.4 | 账户执行入口的其余工作 | 0.001502 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：7346826 ns = 7346826 ns.

## JRAFT 12.1  提交至账户计算开始 — 1.435 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 状态机推进的其余工作 | 0.611406 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | 解码字节的其余工作（共用方法） | 0.593178 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.210673 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.015293 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.004537 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1435087 ns = 1435087 ns.
