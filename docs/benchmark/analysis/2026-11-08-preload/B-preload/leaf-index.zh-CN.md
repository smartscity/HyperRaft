# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 5.607 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 未被方法探针覆盖的时间 | 3.303386 | 未定位 | `UNOBSERVED` |
| 1.1.2 | 请求编码的其余工作 | 1.656507 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | 客户端提交入口的其余工作 | 0.534519 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.4 | 写出请求字段 | 0.112711 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：5607123 ns = 5607123 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 1.653 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 1.534218 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 客户端提交入口的其余工作 | 0.118512 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

加总校验：1652730 ns = 1652730 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 1.832 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 1.832065 | 线程交接 | `UNOBSERVED` |

加总校验：1832065 ns = 1832065 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 0.616 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 检查请求与接纳的其余工作 | 0.273932 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.2 | 取出后整理并创建处理对象 | 0.253945 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.3 | 分配索引、创建日志并绑定请求 | 0.041448 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.4 | 未被方法探针覆盖的时间 | 0.029024 | 未定位 | `UNOBSERVED` |
| 1.4.5 | 交给接纳处理器的其余工作 | 0.017172 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

加总校验：615521 ns = 615521 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 4.557 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 未被方法探针覆盖的时间 | 2.367896 | 未定位 | `UNOBSERVED` |
| 1.1.2 | 请求编码的其余工作 | 0.652589 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | 写出请求字段 | 0.597587 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.4 | 向 Disruptor 发布请求 | 0.518278 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | JRaft 任务构建与结果回调 | 0.378909 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.041348 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：4556607 ns = 4556607 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.264 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 未被方法探针覆盖的时间 | 0.185374 | 未定位 | `UNOBSERVED` |
| 1.2.2 | 请求检查与日志任务构建 | 0.078296 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

加总校验：263670 ns = 263670 ns.

## HYPERRAFT 3.1  账户计算 — 1.209 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 1.182050 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 账户执行入口的其余工作 | 0.020869 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | 读取计算结果 | 0.005831 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：1208750 ns = 1208750 ns.

## JRAFT 3.1  账户计算 — 0.993 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 0.849407 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 账户执行入口的其余工作 | 0.121708 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | 读取计算结果 | 0.021601 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：992716 ns = 992716 ns.

## HYPERRAFT 4.1  账户状态安装 — 2.910 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 加入账户回执 | 2.309839 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.2 | 安装账户状态的其余工作 | 0.485689 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.3 | 安装共享历史记录 | 0.056063 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | 创建回执历史副本 | 0.017613 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | 创建事件历史副本 | 0.014658 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.6 | 账户执行入口的其余工作 | 0.013324 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | 加入账户事件 | 0.012694 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：2909880 ns = 2909880 ns.

## JRAFT 4.1  账户状态安装 — 2.036 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 0.824070 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 加入账户回执 | 0.749662 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.3 | 安装共享历史记录 | 0.322973 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | 账户执行入口的其余工作 | 0.076914 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.5 | 创建回执历史副本 | 0.025037 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.6 | 创建事件历史副本 | 0.021400 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | 加入账户事件 | 0.015609 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：2035665 ns = 2035665 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.049 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 未被方法探针覆盖的时间 | 0.034685 | 未定位 | `UNOBSERVED` |
| 5.1.2 | 账户执行入口的其余工作 | 0.014177 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：48862 ns = 48862 ns.

## HYPERRAFT 5.2  执行完成至客户端观察到结果 — 9.546 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 检查完成状态、取回结果 | 7.072674 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | 请求编码的其余工作 | 1.009648 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | 结果编码的其余工作 | 0.510575 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | 请求解码的其余工作 | 0.403864 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | 结果解码的其余工作 | 0.269644 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | 未被方法探针覆盖的时间 | 0.218177 | 未定位 | `UNOBSERVED` |
| 5.2.7 | 写出结果字段 | 0.025267 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.8 | 读入结果字段 | 0.024767 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | 查找账户回执 | 0.010890 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

加总校验：9545506 ns = 9545506 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 2.527 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 状态机推进的其余工作 | 0.807980 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.2 | 请求编码的其余工作 | 0.588169 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.3 | 请求解码的其余工作 | 0.360764 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.4 | 结果编码的其余工作 | 0.322033 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | 结果解码的其余工作 | 0.293239 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.6 | 读入结果字段 | 0.091100 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.7 | 写出结果字段 | 0.037891 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | 账户执行入口的其余工作 | 0.025518 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：2526694 ns = 2526694 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 15.988 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 构建日志存储任务 | 8.508451 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.2 | 准备存储及复制的其余工作 | 5.539217 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | 登记可复制日志 | 1.359892 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | 放入存储队列并通知消费者 | 0.466922 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | 创建存储票据与入队的其余工作 | 0.103785 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.6 | 检查请求与接纳的其余工作 | 0.009968 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：15988235 ns = 15988235 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.040 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 2.836983 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 请求检查与日志任务构建 | 0.121397 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | 未被方法探针覆盖的时间 | 0.073737 | 未定位 | `UNOBSERVED` |
| 6.1.4 | 检查索引及日志冲突 | 0.007845 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3039962 ns = 3039962 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 4.728 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 打开文件、替换与关闭等其余工作 | 2.186590 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.2 | 调用 force 等待持久化 | 2.008595 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.3 | 写日志段的其余工作 | 0.207428 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | 调用 FileChannel 写入 | 0.169756 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.055134 | 未定位 | `UNOBSERVED` |
| 7.1.6 | 编码日志记录 | 0.043922 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.7 | 日志存储调用的其余工作 | 0.034164 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | 编码与保存持久化元数据 | 0.018113 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | 发布持久化状态的其余工作 | 0.004318 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4728020 ns = 4728020 ns.

## JRAFT 7.1  Leader 日志存储调用 — 2.883 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 2.599800 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 编码日志并加入 WriteBatch | 0.091531 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.3 | 组织写批次的其余工作 | 0.078196 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | 组织 RocksDB 写入的其余工作 | 0.071423 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.042290 | 未定位 | `UNOBSERVED` |

加总校验：2883240 ns = 2883240 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 1.863 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 1.863190 | 线程交接 | `UNOBSERVED` |

加总校验：1863190 ns = 1863190 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.251 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.250602 | 线程交接 | `UNOBSERVED` |

加总校验：250602 ns = 250602 ns.

## HYPERRAFT 8.3  对端日志持久化 — 3.971 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 2.863304 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 0.513570 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 调用 FileChannel 写入 | 0.406840 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.4 | 未被方法探针覆盖的时间 | 0.080371 | 未定位 | `UNOBSERVED` |
| 8.3.5 | 写日志段的其余工作 | 0.080299 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.6 | 编码日志记录 | 0.013987 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 编码与保存持久化元数据 | 0.009608 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | 发布持久化状态的其余工作 | 0.003396 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：3971375 ns = 3971375 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.101 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.101406 | 线程交接 | `UNOBSERVED` |

加总校验：101406 ns = 101406 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 2.270 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 2.269627 | 线程交接 | `UNOBSERVED` |

加总校验：2269627 ns = 2269627 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 7.635 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 7.635353 | 线程交接 | `UNOBSERVED` |

加总校验：7635353 ns = 7635353 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 16.640 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 构建日志存储任务 | 8.517508 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.2 | 准备存储及复制的其余工作 | 5.556529 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | 登记可复制日志 | 1.359892 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | 创建存储票据与入队的其余工作 | 0.525093 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.5 | 放入存储队列并通知消费者 | 0.466922 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.6 | 准备对端复制请求 | 0.117239 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | 安排复制的其余工作 | 0.086612 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.009968 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：16639763 ns = 16639763 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 8.456 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 8.456200 | 线程交接 | `UNOBSERVED` |

加总校验：8456200 ns = 8456200 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.108 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.105277 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.003055 | 未定位 | `UNOBSERVED` |

加总校验：108332 ns = 108332 ns.

## JRAFT 9.1  接纳至首次发送 — 4.936 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 分配索引、内存登记与磁盘发布 | 2.836983 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | 未被方法探针覆盖的时间 | 1.970062 | 未定位 | `UNOBSERVED` |
| 9.1.3 | 请求检查与日志任务构建 | 0.121397 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | 检查索引及日志冲突 | 0.007845 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：4936287 ns = 4936287 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 7.635 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 7.635353 | 线程交接 | `UNOBSERVED` |

加总校验：7635353 ns = 7635353 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.047 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.047288 | 未定位 | `UNOBSERVED` |

加总校验：47288 ns = 47288 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.325 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 未被方法探针覆盖的时间 | 0.251632 | 未定位 | `UNOBSERVED` |
| 10.1.2 | 放入存储队列并通知消费者 | 0.024486 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | 推进提交位置 | 0.023184 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | 构建提交位置存储任务 | 0.012773 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | 创建存储票据与入队的其余工作 | 0.006412 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1.6 | 取出后整理并创建处理对象 | 0.006401 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：324888 ns = 324888 ns.

## HYPERRAFT 11.1  提交位置持久化 — 2.036 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 0.868514 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 0.803582 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.281296 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 编码与保存持久化元数据 | 0.067706 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | 未被方法探针覆盖的时间 | 0.006503 | 未定位 | `UNOBSERVED` |
| 11.1.6 | 更新提交记录的其余工作 | 0.005190 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.003246 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2036037 ns = 2036037 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.325 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 未被方法探针覆盖的时间 | 0.251632 | 未定位 | `UNOBSERVED` |
| 12.1.2 | 放入存储队列并通知消费者 | 0.024486 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | 推进提交位置 | 0.023184 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | 构建提交位置存储任务 | 0.012773 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | 创建存储票据与入队的其余工作 | 0.006412 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1.6 | 取出后整理并创建处理对象 | 0.006401 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：324888 ns = 324888 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 2.036 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 0.868514 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 0.803582 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.281296 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 编码与保存持久化元数据 | 0.067706 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | 未被方法探针覆盖的时间 | 0.006503 | 未定位 | `UNOBSERVED` |
| 12.2.6 | 更新提交记录的其余工作 | 0.005190 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.003246 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2036037 ns = 2036037 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.073 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.072595 | 未定位 | `UNOBSERVED` |

加总校验：72595 ns = 72595 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 5.760 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 未被方法探针覆盖的时间 | 2.643659 | 未定位 | `UNOBSERVED` |
| 12.4.2 | 请求解码的其余工作 | 2.629416 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.3 | 账户执行入口的其余工作 | 0.267821 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 12.4.4 | 读入请求字段 | 0.219110 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |

加总校验：5760006 ns = 5760006 ns.

## JRAFT 12.1  提交至账户计算开始 — 2.009 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 状态机推进的其余工作 | 1.158275 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.2 | 请求解码的其余工作 | 0.623977 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.201447 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.018554 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.006782 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：2009035 ns = 2009035 ns.
