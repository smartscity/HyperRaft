# 最细观测区间完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 23.010 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | 占额度、创建结果对象、加入登记表 | 11.043746 | 内存操作 | `io.hyperraft.runtime.state.PendingApplyResults.reserve` |
| 1.1 | 构造结果收条与追加调用的其余代码 | 5.087844 | 内存操作 | `io.hyperraft.server.write.GroupWrites.receipt` |
| 1.1 | 检查请求、调用收条工厂的其余代码 | 3.685702 | 内存操作 | `io.hyperraft.server.write.GroupWrites.accept` |
| 1.1 | 未被方法探针覆盖的时间 | 1.095460 | 未定位 | `UNOBSERVED` |
| 1.1 | 客户端提交入口的其余工作 | 0.833432 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | 编码字节的其余工作（共用方法） | 0.644909 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | 生产写入准入的其余工作 | 0.439829 | 内存操作 | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | GroupWrites.lambda$receipt$2 | 0.057157 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |
| 1.1 | 写出请求字段 | 0.052236 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.024355 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | 准入方法未观测的内部工作 | 0.020262 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | 进入本地结果预留的其余工作 | 0.017895 | 内存操作 | `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` |
| 1.1 | GroupWrites.lambda$accept$0 | 0.004877 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$accept$0` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.002170 | 未定位 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

加总校验：23009874 ns = 23009874 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.584 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2 | 把请求发布到有界队列 | 0.567400 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | GroupWrites.lambda$receipt$2 | 0.016887 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |

加总校验：584287 ns = 584287 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 3.505 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3 | 跨线程操作与交接，内部未知 | 3.504660 | 线程交接 | `UNOBSERVED` |

加总校验：3504660 ns = 3504660 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 1.352 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4 | 取出后整理并创建处理对象 | 0.785451 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | 检查请求与接纳的其余工作 | 0.346028 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | 分配索引、创建日志并绑定请求 | 0.107268 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | 未被方法探针覆盖的时间 | 0.079003 | 未定位 | `UNOBSERVED` |
| 1.4 | 交给接纳处理器的其余工作 | 0.014904 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4 | ReplicaInbox.lambda$appendWork$4 | 0.011382 | 未定位 | `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` |
| 1.4 | LeaderAppendFlow.lambda$append$0 | 0.007598 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` |

加总校验：1351634 ns = 1351634 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 2.954 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | 未被方法探针覆盖的时间 | 0.788421 | 未定位 | `UNOBSERVED` |
| 1.1 | JRaft 任务构建与结果回调 | 0.766191 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | 向 Disruptor 发布请求 | 0.660132 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | 编码字节的其余工作（共用方法） | 0.449442 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.112996 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | 写出请求字段 | 0.101413 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | JRaft 提交适配器的其余工作 | 0.048622 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |
| 1.1 | NodeImpl.lambda$apply$6 | 0.017438 | 未定位 | `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.009685 | 未定位 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

加总校验：2954340 ns = 2954340 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.000 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|

加总校验：0 ns = 0 ns.

## HYPERRAFT 3.1  账户计算 — 1.883 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | 计算账户结果、构建变更集合 | 1.830795 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | 读取计算结果 | 0.035135 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |
| 3.1 | 账户执行入口的其余工作 | 0.011613 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.005019 | 未定位 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |

加总校验：1882562 ns = 1882562 ns.

## JRAFT 3.1  账户计算 — 2.958 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | AccountComputation.lambda$prepare$0 | 2.508370 | 未定位 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | 计算账户结果、构建变更集合 | 0.419068 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | 账户执行入口的其余工作 | 0.020608 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | 读取计算结果 | 0.010290 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：2958336 ns = 2958336 ns.

## HYPERRAFT 4.1  账户状态安装 — 1.284 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 安装共享历史记录 | 1.258445 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 安装账户状态的其余工作 | 0.013555 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 加入账户回执 | 0.003663 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 加入账户事件 | 0.002925 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1 | 创建事件历史副本 | 0.002080 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | 创建回执历史副本 | 0.001907 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 账户执行入口的其余工作 | 0.001740 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1284315 ns = 1284315 ns.

## JRAFT 4.1  账户状态安装 — 0.691 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 加入账户回执 | 0.334133 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 安装共享历史记录 | 0.281764 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 安装账户状态的其余工作 | 0.030812 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 创建回执历史副本 | 0.013262 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 加入账户事件 | 0.011044 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |
| 4.1 | 账户执行入口的其余工作 | 0.010561 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | 创建事件历史副本 | 0.009691 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |

加总校验：691267 ns = 691267 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 2.023 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.714288 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | 结果编码的其余工作 | 0.225197 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | 结果编码与保存的其余工作 | 0.029763 | 计算 / 编码 | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | 未被方法探针覆盖的时间 | 0.018813 | 未定位 | `UNOBSERVED` |
| 5.1 | 写出结果字段 | 0.015729 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 编码字节的其余工作（共用方法） | 0.013121 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 账户执行入口的其余工作 | 0.003529 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | GroupWrites.lambda$receipt$1 | 0.002564 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$1` |

加总校验：2023004 ns = 2023004 ns.

## HYPERRAFT 5.2  执行标记至发布进度与通知 — 0.277 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2 | 未被方法探针覆盖的时间 | 0.276839 | 未定位 | `UNOBSERVED` |

加总校验：276839 ns = 276839 ns.

## HYPERRAFT 5.3  通知发布至消费开始（含唤醒） — 0.140 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.3 | 跨线程操作与交接，内部未知 | 0.139867 | 线程交接 | `UNOBSERVED` |

加总校验：139867 ns = 139867 ns.

## HYPERRAFT 5.4  消费通知至成功判断 — 0.042 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.4 | 核对结果、任期与截止时间 | 0.035001 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | 消费通知与到期收条 | 0.004215 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | GroupWrites.lambda$drain$3 | 0.001566 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$drain$3` |
| 5.4 | 消费本次通知 | 0.001174 | 线程交接 | `io.hyperraft.server.write.WriteNotice.consumed` |

加总校验：41956 ns = 41956 ns.

## HYPERRAFT 5.5  成功判断至开始派发 — 3.228 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.5 | 递减客户端在途计数 | 1.328067 | 内存操作 | `io.hyperraft.observability.metric.ClientObservation.inflightReleased` |
| 5.5 | 核对结果、任期与截止时间 | 0.789532 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | 移除收条并归还额度 | 0.471647 | 内存操作 | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | 创建捕获当前结果的交付任务 | 0.321584 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.delivery` |
| 5.5 | 移出结果登记表、归还额度 | 0.260202 | 内存操作 | `io.hyperraft.runtime.state.PendingApplyResults.release` |
| 5.5 | 消费通知与到期收条 | 0.011327 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | 关闭结果和通知的其余代码 | 0.010564 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.close` |
| 5.5 | 清除结果状态并解除登记 | 0.010524 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.close` |
| 5.5 | 派发结果及调用方回调 | 0.006379 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | 执行交付回调的其余代码 | 0.005852 | 线程交接 | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.5 | 计数减一并保持非负 | 0.004329 | 计算 / 编码 | `io.hyperraft.observability.metric.ClientObservation.lambda$inflightReleased$0` |
| 5.5 | 未被方法探针覆盖的时间 | 0.003042 | 未定位 | `UNOBSERVED` |
| 5.5 | 复制结果字节 | 0.002642 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5 | 关闭通知并移出待处理队列 | 0.000983 | 内存操作 | `io.hyperraft.server.write.WriteNotice.close` |
| 5.5 | 取消本地通知订阅 | 0.000852 | 内存操作 | `io.hyperraft.runtime.state.ApplyResultNotification.close` |

加总校验：3227526 ns = 3227526 ns.

## HYPERRAFT 5.6  派发、解码至调用方完成 — 20.414 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.6 | 结果解码与调用方 Future 传递的其余代码 | 14.441764 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` |
| 5.6 | 结果解码的其余工作 | 2.064829 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | 记录完成时间、创建终态对象 | 0.969745 | 内存操作 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.6 | 记录结果次数和延迟指标 | 0.917147 | 内存操作 | `io.hyperraft.observability.metric.ClientObservation.completed` |
| 5.6 | 把写入状态映射为指标类别 | 0.889990 | 计算 / 编码 | `io.hyperraft.server.write.WriteCompletionTracker.result` |
| 5.6 | AccountCodec.lambda$decodeResult$5 | 0.865706 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.6 | 指标与服务端 Future 传递的其余代码 | 0.214156 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` |
| 5.6 | 读入结果字段 | 0.022422 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.6 | 解码字节的其余工作（共用方法） | 0.014624 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | 执行交付回调的其余代码 | 0.013735 | 线程交接 | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |

加总校验：20414118 ns = 20414118 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 3.186 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | 结果编码的其余工作 | 1.961960 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | AccountCodec.lambda$encodeResult$4 | 0.439751 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | 记录完成时间、创建终态对象 | 0.286685 | 内存操作 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.1 | AccountCodec.lambda$decodeResult$5 | 0.162935 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.1 | 结果解码的其余工作 | 0.148464 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | 状态机推进的其余工作 | 0.078465 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | 写出结果字段 | 0.023469 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 编码字节的其余工作（共用方法） | 0.019160 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 读入结果字段 | 0.018393 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | 解码字节的其余工作（共用方法） | 0.016117 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | 账户执行入口的其余工作 | 0.010609 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | JraftAccountLane.lambda$submit$0 | 0.010217 | 未定位 | `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` |
| 5.1 | JraftAccountReplica.lambda$append$0 | 0.009382 | 未定位 | `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` |

加总校验：3185607 ns = 3185607 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 7.081 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 准备存储及复制的其余工作 | 3.350372 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | 构建日志存储任务 | 2.291706 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | 登记可复制日志 | 0.813439 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | 放入存储队列并通知消费者 | 0.594462 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | 创建存储票据与入队的其余工作 | 0.014125 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | 检查请求与接纳的其余工作 | 0.009829 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 6.1 | LeaderAppendFlow.lambda$persist$1 | 0.004252 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |
| 6.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003119 | 未定位 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |

加总校验：7081304 ns = 7081304 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 4.337 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 分配索引、内存登记与磁盘发布 | 4.155204 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | 请求检查与日志任务构建 | 0.095610 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | 未被方法探针覆盖的时间 | 0.074530 | 未定位 | `UNOBSERVED` |
| 6.1 | LogManagerImpl.lambda$appendEntries$4 | 0.007357 | 未定位 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |
| 6.1 | 检查索引及日志冲突 | 0.004701 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：4337402 ns = 4337402 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 1.943 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | 打开文件、替换与关闭等其余工作 | 0.608079 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | 调用 force 等待持久化 | 0.595023 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | 写日志段的其余工作 | 0.251662 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | 调用 FileChannel 写入 | 0.181428 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | 未被方法探针覆盖的时间 | 0.092607 | 未定位 | `UNOBSERVED` |
| 7.1 | 编码日志记录 | 0.072903 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | FileLogStorage.lambda$new$1 | 0.054190 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 7.1 | FileLogStorage.lambda$new$0 | 0.032708 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 7.1 | 日志存储调用的其余工作 | 0.032645 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | 编码与保存持久化元数据 | 0.018298 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | 发布持久化状态的其余工作 | 0.003115 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1942658 ns = 1942658 ns.

## JRAFT 7.1  Leader 日志存储调用 — 1.408 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | RocksDB 写调用（含 native 内部） | 1.235136 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1 | 编码日志并加入 WriteBatch | 0.066820 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | 组织写批次的其余工作 | 0.042376 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | RocksDBLogStorage.lambda$appendEntries$1 | 0.037669 | 未定位 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` |
| 7.1 | 组织 RocksDB 写入的其余工作 | 0.017368 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | 未被方法探针覆盖的时间 | 0.008677 | 未定位 | `UNOBSERVED` |

加总校验：1408046 ns = 1408046 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 3.223 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 3.223148 | 线程交接 | `UNOBSERVED` |

加总校验：3223148 ns = 3223148 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.260 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2 | 跨线程操作与交接，内部未知 | 0.260191 | 线程交接 | `UNOBSERVED` |

加总校验：260191 ns = 260191 ns.

## HYPERRAFT 8.3  对端日志持久化 — 1.111 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3 | 打开文件、替换与关闭等其余工作 | 0.370076 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | 调用 force 等待持久化 | 0.366541 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | 未被方法探针覆盖的时间 | 0.094991 | 未定位 | `UNOBSERVED` |
| 8.3 | 写日志段的其余工作 | 0.090469 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | 调用 FileChannel 写入 | 0.087678 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | 编码与保存持久化元数据 | 0.034592 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | FileLogStorage.lambda$new$0 | 0.031869 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 8.3 | FileLogStorage.lambda$new$1 | 0.027174 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 8.3 | 编码日志记录 | 0.005679 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | 发布持久化状态的其余工作 | 0.002313 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1111382 ns = 1111382 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.244 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4 | 跨线程操作与交接，内部未知 | 0.244164 | 线程交接 | `UNOBSERVED` |

加总校验：244164 ns = 244164 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 0.541 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5 | 跨线程操作与交接，内部未知 | 0.540943 | 线程交接 | `UNOBSERVED` |

加总校验：540943 ns = 540943 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 9.612 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 9.612271 | 线程交接 | `UNOBSERVED` |

加总校验：9612271 ns = 9612271 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 9.186 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 准备存储及复制的其余工作 | 3.822271 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | 构建日志存储任务 | 2.291706 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | 安排复制的其余工作 | 1.118999 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | 登记可复制日志 | 0.813439 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | 放入存储队列并通知消费者 | 0.594462 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | 准备对端复制请求 | 0.514155 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | 创建存储票据与入队的其余工作 | 0.014125 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | 检查请求与接纳的其余工作 | 0.009829 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 9.1 | LeaderAppendFlow.lambda$persist$1 | 0.004252 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |
| 9.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003119 | 未定位 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |

加总校验：9186357 ns = 9186357 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 5.380 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 5.379828 | 线程交接 | `UNOBSERVED` |

加总校验：5379828 ns = 5379828 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.134 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 推进提交位置 | 0.131410 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | 未被方法探针覆盖的时间 | 0.002137 | 未定位 | `UNOBSERVED` |

加总校验：133547 ns = 133547 ns.

## JRAFT 9.1  接纳至首次发送 — 3.888 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 分配索引、内存登记与磁盘发布 | 3.815725 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | 请求检查与日志任务构建 | 0.067897 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | 检查索引及日志冲突 | 0.004701 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |

加总校验：3888323 ns = 3888323 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 9.612 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 9.612271 | 线程交接 | `UNOBSERVED` |

加总校验：9612271 ns = 9612271 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.051 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 未被方法探针覆盖的时间 | 0.050925 | 未定位 | `UNOBSERVED` |

加总校验：50925 ns = 50925 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 0.207 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1 | 放入存储队列并通知消费者 | 0.126187 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | 创建存储票据与入队的其余工作 | 0.054568 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | 推进提交位置 | 0.019258 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | 构建提交位置存储任务 | 0.006559 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |

加总校验：206572 ns = 206572 ns.

## HYPERRAFT 11.1  提交位置持久化 — 1.804 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1 | 打开文件、替换与关闭等其余工作 | 0.961338 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | 调用 force 等待持久化 | 0.672394 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | 调用 FileChannel 写入 | 0.082605 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | FileLogStorage.lambda$new$0 | 0.036623 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 11.1 | FileLogStorage.lambda$new$1 | 0.030857 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 11.1 | 编码与保存持久化元数据 | 0.009250 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005903 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 11.1 | 更新提交记录的其余工作 | 0.003555 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | 发布持久化状态的其余工作 | 0.001868 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1804393 ns = 1804393 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 0.207 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 放入存储队列并通知消费者 | 0.126187 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | 创建存储票据与入队的其余工作 | 0.054568 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | 推进提交位置 | 0.019258 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | 构建提交位置存储任务 | 0.006559 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |

加总校验：206572 ns = 206572 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 1.804 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2 | 打开文件、替换与关闭等其余工作 | 0.961338 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | 调用 force 等待持久化 | 0.672394 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | 调用 FileChannel 写入 | 0.082605 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | FileLogStorage.lambda$new$0 | 0.036623 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 12.2 | FileLogStorage.lambda$new$1 | 0.030857 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 12.2 | 编码与保存持久化元数据 | 0.009250 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005903 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 12.2 | 更新提交记录的其余工作 | 0.003555 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | 发布持久化状态的其余工作 | 0.001868 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1804393 ns = 1804393 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.122 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3 | 未被方法探针覆盖的时间 | 0.120020 | 未定位 | `UNOBSERVED` |
| 12.3 | LeaderReplicationFlow.lambda$advanceCommit$7 | 0.001779 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` |

加总校验：121799 ns = 121799 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 2.517 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4 | 未被方法探针覆盖的时间 | 1.352722 | 未定位 | `UNOBSERVED` |
| 12.4 | 解码字节的其余工作（共用方法） | 1.133736 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | AccountCodec.lambda$decode$3 | 0.015752 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.4 | 读入请求字段 | 0.009997 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | 账户执行入口的其余工作 | 0.005155 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：2517362 ns = 2517362 ns.

## JRAFT 12.1  提交至账户计算开始 — 3.256 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 解码字节的其余工作（共用方法） | 1.835211 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | 未被方法探针覆盖的时间 | 0.893786 | 未定位 | `UNOBSERVED` |
| 12.1 | 状态机推进的其余工作 | 0.477296 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | AccountCodec.lambda$decode$3 | 0.033343 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.1 | 读入请求字段 | 0.012197 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | 账户执行入口的其余工作 | 0.003935 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：3255768 ns = 3255768 ns.
