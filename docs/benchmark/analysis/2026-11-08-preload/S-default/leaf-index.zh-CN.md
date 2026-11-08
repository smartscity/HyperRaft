# 原子子步骤完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 12.687 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | 未被方法探针覆盖的时间 | 5.765470 | 未定位 | `UNOBSERVED` |
| 1.1.2 | 客户端提交入口的其余工作 | 4.982445 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1.3 | 请求编码的其余工作 | 1.912086 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 写出请求字段 | 0.027251 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |

加总校验：12687252 ns = 12687252 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.660 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 把请求发布到有界队列 | 0.621552 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2.2 | 客户端提交入口的其余工作 | 0.038071 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |

加总校验：659623 ns = 659623 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 6.868 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3.1 | 跨线程操作与交接，内部未知 | 6.868415 | 线程交接 | `UNOBSERVED` |

加总校验：6868415 ns = 6868415 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 2.522 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4.1 | 分配索引、创建日志并绑定请求 | 1.815945 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4.2 | 检查请求与接纳的其余工作 | 0.379780 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4.3 | 取出后整理并创建处理对象 | 0.265847 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4.4 | 未被方法探针覆盖的时间 | 0.036458 | 未定位 | `UNOBSERVED` |
| 1.4.5 | 交给接纳处理器的其余工作 | 0.023614 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |

加总校验：2521644 ns = 2521644 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 7.961 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1.1 | JRaft 任务构建与结果回调 | 3.249233 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1.2 | 向 Disruptor 发布请求 | 1.972049 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1.3 | 请求编码的其余工作 | 1.715628 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1.4 | 未被方法探针覆盖的时间 | 0.874465 | 未定位 | `UNOBSERVED` |
| 1.1.5 | 写出请求字段 | 0.093745 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1.6 | JRaft 提交适配器的其余工作 | 0.055634 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |

加总校验：7960754 ns = 7960754 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.695 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2.1 | 未被方法探针覆盖的时间 | 0.617932 | 未定位 | `UNOBSERVED` |
| 1.2.2 | 请求检查与日志任务构建 | 0.076723 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |

加总校验：694655 ns = 694655 ns.

## HYPERRAFT 3.1  账户计算 — 0.035 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 0.028233 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 读取计算结果 | 0.004608 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1.3 | 账户执行入口的其余工作 | 0.002064 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：34905 ns = 34905 ns.

## JRAFT 3.1  账户计算 — 0.512 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1.1 | 计算账户结果、构建变更集合 | 0.462475 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1.2 | 账户执行入口的其余工作 | 0.028403 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1.3 | 读取计算结果 | 0.021079 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：511957 ns = 511957 ns.

## HYPERRAFT 4.1  账户状态安装 — 0.723 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 创建事件历史副本 | 0.553625 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.2 | 安装共享历史记录 | 0.144079 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | 安装账户状态的其余工作 | 0.011281 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.4 | 加入账户事件 | 0.005901 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1.5 | 加入账户回执 | 0.003787 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.6 | 创建回执历史副本 | 0.002695 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.7 | 账户执行入口的其余工作 | 0.001694 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：723062 ns = 723062 ns.

## JRAFT 4.1  账户状态安装 — 3.114 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1.1 | 安装账户状态的其余工作 | 2.112969 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1.2 | 安装共享历史记录 | 0.464338 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1.3 | 加入账户回执 | 0.442578 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1.4 | 创建回执历史副本 | 0.030166 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1.5 | 账户执行入口的其余工作 | 0.024386 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1.6 | 创建事件历史副本 | 0.021260 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1.7 | 加入账户事件 | 0.018184 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：3113881 ns = 3113881 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 0.013 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 未被方法探针覆盖的时间 | 0.007233 | 未定位 | `UNOBSERVED` |
| 5.1.2 | 账户执行入口的其余工作 | 0.005771 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：13004 ns = 13004 ns.

## HYPERRAFT 5.2  执行完成至客户端观察到结果 — 19.521 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2.1 | 检查完成状态、取回结果 | 6.809412 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.poll` |
| 5.2.2 | 结果编码的其余工作 | 6.536642 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.2.3 | 请求编码的其余工作 | 3.538024 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.2.4 | 结果解码的其余工作 | 1.955850 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.2.5 | 请求解码的其余工作 | 0.289260 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.2.6 | 写出结果字段 | 0.207809 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.2.7 | 未被方法探针覆盖的时间 | 0.148919 | 未定位 | `UNOBSERVED` |
| 5.2.8 | 读入结果字段 | 0.023104 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.2.9 | 查找账户回执 | 0.011792 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.get` |

加总校验：19520812 ns = 19520812 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 1.781 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1.1 | 请求编码的其余工作 | 0.576898 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1.2 | 状态机推进的其余工作 | 0.472252 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1.3 | 结果编码的其余工作 | 0.243015 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1.4 | 结果解码的其余工作 | 0.213740 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1.5 | 请求解码的其余工作 | 0.213339 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1.6 | 写出结果字段 | 0.028804 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1.7 | 读入结果字段 | 0.019837 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1.8 | 账户执行入口的其余工作 | 0.013445 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1781330 ns = 1781330 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 5.144 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 准备存储及复制的其余工作 | 2.904140 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1.2 | 构建日志存储任务 | 1.155901 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1.3 | 登记可复制日志 | 0.663781 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1.4 | 放入存储队列并通知消费者 | 0.292006 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1.5 | 安排复制的其余工作 | 0.062156 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1.6 | 准备对端复制请求 | 0.032388 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1.7 | 创建存储票据与入队的其余工作 | 0.017984 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1.8 | 检查请求与接纳的其余工作 | 0.015529 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：5143885 ns = 5143885 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 1.723 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1.1 | 分配索引、内存登记与磁盘发布 | 1.641517 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1.2 | 请求检查与日志任务构建 | 0.075001 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1.3 | 检查索引及日志冲突 | 0.006653 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：1723171 ns = 1723171 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 11.364 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | 打开文件、替换与关闭等其余工作 | 7.323021 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1.2 | 调用 force 等待持久化 | 1.777133 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1.3 | 调用 FileChannel 写入 | 1.244247 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1.4 | 未被方法探针覆盖的时间 | 0.574824 | 未定位 | `UNOBSERVED` |
| 7.1.5 | 编码与保存持久化元数据 | 0.203231 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1.6 | 写日志段的其余工作 | 0.183343 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1.7 | 日志存储调用的其余工作 | 0.040214 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1.8 | 编码日志记录 | 0.012864 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1.9 | 发布持久化状态的其余工作 | 0.004749 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：11363626 ns = 11363626 ns.

## JRAFT 7.1  Leader 日志存储调用 — 3.517 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1.1 | RocksDB 写调用（含 native 内部） | 2.898318 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1.2 | 组织 RocksDB 写入的其余工作 | 0.402652 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1.3 | 组织写批次的其余工作 | 0.131777 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1.4 | 编码日志并加入 WriteBatch | 0.053549 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1.5 | 未被方法探针覆盖的时间 | 0.031089 | 未定位 | `UNOBSERVED` |

加总校验：3517385 ns = 3517385 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 6.509 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 6.509397 | 线程交接 | `UNOBSERVED` |

加总校验：6509397 ns = 6509397 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.464 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2.1 | 跨线程操作与交接，内部未知 | 0.463770 | 线程交接 | `UNOBSERVED` |

加总校验：463770 ns = 463770 ns.

## HYPERRAFT 8.3  对端日志持久化 — 5.652 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3.1 | 调用 force 等待持久化 | 3.985201 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3.2 | 打开文件、替换与关闭等其余工作 | 1.323314 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3.3 | 调用 FileChannel 写入 | 0.128310 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3.4 | 写日志段的其余工作 | 0.117931 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3.5 | 未被方法探针覆盖的时间 | 0.071864 | 未定位 | `UNOBSERVED` |
| 8.3.6 | 编码日志记录 | 0.011261 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3.7 | 编码与保存持久化元数据 | 0.009538 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3.8 | 发布持久化状态的其余工作 | 0.004448 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：5651867 ns = 5651867 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.115 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4.1 | 跨线程操作与交接，内部未知 | 0.114885 | 线程交接 | `UNOBSERVED` |

加总校验：114885 ns = 114885 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 3.735 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5.1 | 跨线程操作与交接，内部未知 | 3.735244 | 线程交接 | `UNOBSERVED` |

加总校验：3735244 ns = 3735244 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 7.284 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1.1 | 跨线程操作与交接，内部未知 | 7.284429 | 线程交接 | `UNOBSERVED` |

加总校验：7284429 ns = 7284429 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 5.189 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 准备存储及复制的其余工作 | 2.904140 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1.2 | 构建日志存储任务 | 1.155901 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1.3 | 登记可复制日志 | 0.663781 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1.4 | 放入存储队列并通知消费者 | 0.292006 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1.5 | 安排复制的其余工作 | 0.073508 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1.6 | 准备对端复制请求 | 0.065663 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1.7 | 创建存储票据与入队的其余工作 | 0.017984 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1.8 | 检查请求与接纳的其余工作 | 0.015529 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |

加总校验：5188512 ns = 5188512 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 16.475 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 16.475163 | 线程交接 | `UNOBSERVED` |

加总校验：16475163 ns = 16475163 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.075 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 推进提交位置 | 0.071263 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3.2 | 未被方法探针覆盖的时间 | 0.003487 | 未定位 | `UNOBSERVED` |

加总校验：74750 ns = 74750 ns.

## JRAFT 9.1  接纳至首次发送 — 4.518 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1.1 | 分配索引、内存登记与磁盘发布 | 4.435881 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1.2 | 请求检查与日志任务构建 | 0.075001 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1.3 | 检查索引及日志冲突 | 0.006653 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：4517535 ns = 4517535 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 7.284 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2.1 | 跨线程操作与交接，内部未知 | 7.284429 | 线程交接 | `UNOBSERVED` |

加总校验：7284429 ns = 7284429 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.065 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3.1 | 未被方法探针覆盖的时间 | 0.065082 | 未定位 | `UNOBSERVED` |

加总校验：65082 ns = 65082 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.666 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1.1 | 未被方法探针覆盖的时间 | 0.578028 | 未定位 | `UNOBSERVED` |
| 10.1.2 | 放入存储队列并通知消费者 | 0.045896 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1.3 | 构建提交位置存储任务 | 0.017392 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1.4 | 推进提交位置 | 0.014126 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1.5 | 创建存储票据与入队的其余工作 | 0.010620 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：666062 ns = 666062 ns.

## HYPERRAFT 11.1  提交位置持久化 — 4.246 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1.1 | 调用 force 等待持久化 | 3.155881 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1.2 | 打开文件、替换与关闭等其余工作 | 1.005309 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1.3 | 调用 FileChannel 写入 | 0.057568 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1.4 | 编码与保存持久化元数据 | 0.010399 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1.5 | 更新提交记录的其余工作 | 0.007213 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1.6 | 未被方法探针覆盖的时间 | 0.006432 | 未定位 | `UNOBSERVED` |
| 11.1.7 | 发布持久化状态的其余工作 | 0.003447 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4246249 ns = 4246249 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.666 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 未被方法探针覆盖的时间 | 0.578028 | 未定位 | `UNOBSERVED` |
| 12.1.2 | 放入存储队列并通知消费者 | 0.045896 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1.3 | 构建提交位置存储任务 | 0.017392 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1.4 | 推进提交位置 | 0.014126 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1.5 | 创建存储票据与入队的其余工作 | 0.010620 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |

加总校验：666062 ns = 666062 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 4.246 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2.1 | 调用 force 等待持久化 | 3.155881 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2.2 | 打开文件、替换与关闭等其余工作 | 1.005309 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2.3 | 调用 FileChannel 写入 | 0.057568 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2.4 | 编码与保存持久化元数据 | 0.010399 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2.5 | 更新提交记录的其余工作 | 0.007213 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2.6 | 未被方法探针覆盖的时间 | 0.006432 | 未定位 | `UNOBSERVED` |
| 12.2.7 | 发布持久化状态的其余工作 | 0.003447 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：4246249 ns = 4246249 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.259 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3.1 | 未被方法探针覆盖的时间 | 0.259278 | 未定位 | `UNOBSERVED` |

加总校验：259278 ns = 259278 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 11.597 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4.1 | 请求解码的其余工作 | 6.672095 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4.2 | 读入请求字段 | 3.699697 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4.3 | 未被方法探针覆盖的时间 | 1.223765 | 未定位 | `UNOBSERVED` |
| 12.4.4 | 账户执行入口的其余工作 | 0.001613 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：11597170 ns = 11597170 ns.

## JRAFT 12.1  提交至账户计算开始 — 3.768 ms

| 子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1.1 | 请求解码的其余工作 | 1.995338 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1.2 | 状态机推进的其余工作 | 1.472383 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1.3 | 未被方法探针覆盖的时间 | 0.268341 | 未定位 | `UNOBSERVED` |
| 12.1.4 | 读入请求字段 | 0.026240 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1.5 | 账户执行入口的其余工作 | 0.005801 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：3768103 ns = 3768103 ns.
