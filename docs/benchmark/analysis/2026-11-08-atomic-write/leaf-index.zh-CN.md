# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 6.925 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 客户端提交入口的其余工作 | 2.854834 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.2 | 未被方法探针覆盖的时间 | 2.730373 | 未定位 | `UNOBSERVED` |
| 1.1.3 | 请求编码的其余工作 | 1.153025 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 写出请求字段 | 0.187140 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：6925372 ns = 6925372 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 3.334 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 3.307982 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 客户端提交入口的其余工作 | 0.025578 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

加总校验：3333560 ns = 3333560 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 1.487 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 1.487018 | 线程交接 | `UNOBSERVED` |

加总校验：1487018 ns = 1487018 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 40.578 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 取出后整理并创建处理对象 | 38.556576 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.2 | 分配索引、创建日志并绑定请求 | 1.113190 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.3 | 检查请求与接纳的其余工作 | 0.753539 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.4 | 未被方法探针覆盖的时间 | 0.129812 | 未定位 | `UNOBSERVED` |
| 1.4.5 | 交给接纳处理器的其余工作 | 0.024396 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

加总校验：40577513 ns = 40577513 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 6.088 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | JRaft 任务构建与结果回调 | 2.679637 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | 请求编码的其余工作 | 1.508971 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.3 | 未被方法探针覆盖的时间 | 1.071623 | 未定位 | `UNOBSERVED` |
| 1.1.4 | 向 Disruptor 发布请求 | 0.652119 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.5 | 写出请求字段 | 0.117449 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.058409 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：6088208 ns = 6088208 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.564 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 未被方法探针覆盖的时间 | 0.480255 | 未定位 | `UNOBSERVED` |
| 1.2.2 | 请求检查与日志任务构建 | 0.083626 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

加总校验：563881 ns = 563881 ns.

## HYPERRAFT 3.1  账户计算 — 39.345 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 账户执行入口的其余工作 | 35.566854 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | 计算账户结果、构建变更集合 | 3.772110 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | 读取计算结果 | 0.006101 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：39345065 ns = 39345065 ns.

## JRAFT 3.1  账户计算 — 21.917 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 账户执行入口的其余工作 | 15.650888 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.2 | 计算账户结果、构建变更集合 | 6.189758 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.3 | 读取计算结果 | 0.076503 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：21917149 ns = 21917149 ns.

## HYPERRAFT 4.1  账户状态安装 — 0.053 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 0.013585 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 安装共享历史记录 | 0.013464 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | 账户执行入口的其余工作 | 0.008646 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.4 | 加入账户事件 | 0.005380 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.5 | 加入账户回执 | 0.004118 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | 创建事件历史副本 | 0.003958 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | 创建回执历史副本 | 0.003457 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |

加总校验：52608 ns = 52608 ns.

## JRAFT 4.1  账户状态安装 — 2.418 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 1.049201 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 加入账户回执 | 0.744843 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.3 | 安装共享历史记录 | 0.466300 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.4 | 创建回执历史副本 | 0.058078 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | 加入账户事件 | 0.051787 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.6 | 账户执行入口的其余工作 | 0.028503 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.7 | 创建事件历史副本 | 0.019266 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

加总校验：2417978 ns = 2417978 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.051 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 未被方法探针覆盖的时间 | 0.026630 | 未定位 | `UNOBSERVED` |
| 5.1.2 | 账户执行入口的其余工作 | 0.024256 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：50886 ns = 50886 ns.

## HYPERRAFT 5.2  执行完成至客户端观察到结果 — 15.400 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 检查完成状态、取回结果 | 8.824288 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | 请求编码的其余工作 | 3.054738 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.3 | 结果编码的其余工作 | 1.258453 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.4 | 请求解码的其余工作 | 1.070229 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.5 | 结果解码的其余工作 | 0.839079 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.6 | 未被方法探针覆盖的时间 | 0.283450 | 未定位 | `UNOBSERVED` |
| 5.2.7 | 读入结果字段 | 0.030888 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.8 | 写出结果字段 | 0.026660 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.9 | 查找账户回执 | 0.012674 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

加总校验：15400459 ns = 15400459 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 4.483 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 请求编码的其余工作 | 1.741285 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | 结果解码的其余工作 | 0.811938 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.3 | 状态机推进的其余工作 | 0.720517 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.4 | 结果编码的其余工作 | 0.634605 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.5 | 请求解码的其余工作 | 0.432899 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | 账户执行入口的其余工作 | 0.068198 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1.7 | 写出结果字段 | 0.041437 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.8 | 读入结果字段 | 0.031699 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |

加总校验：4482578 ns = 4482578 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 6.434 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 登记可复制日志 | 2.386630 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.2 | 准备存储及复制的其余工作 | 2.043609 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.3 | 构建日志存储任务 | 1.171870 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.4 | 放入存储队列并通知消费者 | 0.690721 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | 创建存储票据与入队的其余工作 | 0.124372 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.6 | 检查请求与接纳的其余工作 | 0.016801 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：6434003 ns = 6434003 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 3.361 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 3.087163 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 请求检查与日志任务构建 | 0.138659 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | 未被方法探针覆盖的时间 | 0.127508 | 未定位 | `UNOBSERVED` |
| 6.1.4 | 检查索引及日志冲突 | 0.007674 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3361004 ns = 3361004 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 4.346 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 调用 force 等待持久化 | 1.705867 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.2 | 打开文件、替换与关闭等其余工作 | 1.492660 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.3 | 写日志段的其余工作 | 0.806437 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.4 | 调用 FileChannel 写入 | 0.152735 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.5 | 编码日志记录 | 0.072265 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.6 | 未被方法探针覆盖的时间 | 0.066314 | 未定位 | `UNOBSERVED` |
| 7.1.7 | 日志存储调用的其余工作 | 0.034855 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | 编码与保存持久化元数据 | 0.010450 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.9 | 发布持久化状态的其余工作 | 0.004609 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4346192 ns = 4346192 ns.

## JRAFT 7.1  Leader 日志存储调用 — 1.727 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 1.069920 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 编码日志并加入 WriteBatch | 0.549376 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.3 | 组织写批次的其余工作 | 0.075912 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | 组织 RocksDB 写入的其余工作 | 0.020809 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.010530 | 未定位 | `UNOBSERVED` |

加总校验：1726547 ns = 1726547 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 2.432 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 2.431735 | 线程交接 | `UNOBSERVED` |

加总校验：2431735 ns = 2431735 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.439 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.439170 | 线程交接 | `UNOBSERVED` |

加总校验：439170 ns = 439170 ns.

## HYPERRAFT 8.3  对端日志持久化 — 4.235 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 1.971545 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 1.215241 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 未被方法探针覆盖的时间 | 0.638804 | 未定位 | `UNOBSERVED` |
| 8.3.4 | 调用 FileChannel 写入 | 0.261709 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.5 | 写日志段的其余工作 | 0.110446 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.6 | 编码日志记录 | 0.013976 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 发布持久化状态的其余工作 | 0.013925 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |
| 8.3.8 | 编码与保存持久化元数据 | 0.009388 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |

加总校验：4235034 ns = 4235034 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.228 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.227987 | 线程交接 | `UNOBSERVED` |

加总校验：227987 ns = 227987 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 2.017 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 2.017219 | 线程交接 | `UNOBSERVED` |

加总校验：2017219 ns = 2017219 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 8.869 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 8.868912 | 线程交接 | `UNOBSERVED` |

加总校验：8868912 ns = 8868912 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 7.150 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 登记可复制日志 | 2.386630 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.2 | 准备存储及复制的其余工作 | 2.060621 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.3 | 构建日志存储任务 | 1.181097 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.4 | 放入存储队列并通知消费者 | 0.690721 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | 安排复制的其余工作 | 0.366304 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | 创建存储票据与入队的其余工作 | 0.327492 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.7 | 准备对端复制请求 | 0.119904 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.016801 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：7149570 ns = 7149570 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 9.351 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 9.351145 | 线程交接 | `UNOBSERVED` |

加总校验：9351145 ns = 9351145 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.219 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.214851 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.004028 | 未定位 | `UNOBSERVED` |

加总校验：218879 ns = 218879 ns.

## JRAFT 9.1  接纳至首次发送 — 8.199 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 未被方法探针覆盖的时间 | 4.965479 | 未定位 | `UNOBSERVED` |
| 9.1.2 | 分配索引、内存登记与磁盘发布 | 3.087163 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.3 | 请求检查与日志任务构建 | 0.138659 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.4 | 检查索引及日志冲突 | 0.007674 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：8198975 ns = 8198975 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 8.869 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 8.868912 | 线程交接 | `UNOBSERVED` |

加总校验：8868912 ns = 8868912 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.054 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.053620 | 未定位 | `UNOBSERVED` |

加总校验：53620 ns = 53620 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.455 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 未被方法探针覆盖的时间 | 0.334644 | 未定位 | `UNOBSERVED` |
| 10.1.2 | 放入存储队列并通知消费者 | 0.056286 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | 推进提交位置 | 0.029556 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.4 | 构建提交位置存储任务 | 0.018235 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.5 | 创建存储票据与入队的其余工作 | 0.010348 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1.6 | 取出后整理并创建处理对象 | 0.005441 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：454510 ns = 454510 ns.

## HYPERRAFT 11.1  提交位置持久化 — 2.138 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 1.157083 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 0.833126 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.115977 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 编码与保存持久化元数据 | 0.011291 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | 更新提交记录的其余工作 | 0.007915 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.6 | 未被方法探针覆盖的时间 | 0.007814 | 未定位 | `UNOBSERVED` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.004388 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2137594 ns = 2137594 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.455 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 未被方法探针覆盖的时间 | 0.334644 | 未定位 | `UNOBSERVED` |
| 12.1.2 | 放入存储队列并通知消费者 | 0.056286 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | 推进提交位置 | 0.029556 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.4 | 构建提交位置存储任务 | 0.018235 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.5 | 创建存储票据与入队的其余工作 | 0.010348 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1.6 | 取出后整理并创建处理对象 | 0.005441 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |

加总校验：454510 ns = 454510 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 2.138 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 1.157083 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 0.833126 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.115977 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 编码与保存持久化元数据 | 0.011291 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | 更新提交记录的其余工作 | 0.007915 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.6 | 未被方法探针覆盖的时间 | 0.007814 | 未定位 | `UNOBSERVED` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.004388 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：2137594 ns = 2137594 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.163 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.162624 | 未定位 | `UNOBSERVED` |

加总校验：162624 ns = 162624 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 5.982 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 请求解码的其余工作 | 3.101566 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | 读入请求字段 | 1.614657 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.3 | 未被方法探针覆盖的时间 | 1.258179 | 未定位 | `UNOBSERVED` |
| 12.4.4 | 账户执行入口的其余工作 | 0.007835 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：5982237 ns = 5982237 ns.

## JRAFT 12.1  提交至账户计算开始 — 3.259 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 请求解码的其余工作 | 1.362326 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | 状态机推进的其余工作 | 1.338532 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.528978 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.020588 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.008807 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：3259231 ns = 3259231 ns.
