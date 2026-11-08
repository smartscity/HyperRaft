# 最细观测区间完整索引

每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。

## HYPERRAFT 1.1  调用端准备至服务入口 — 16.512 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | 未被方法探针覆盖的时间 | 5.755975 | 未定位 | `UNOBSERVED` |
| 1.1 | 检查请求、调用收条工厂的其余代码 | 4.454465 | 内存操作 | `io.hyperraft.server.write.GroupWrites.accept` |
| 1.1 | 构造结果收条与追加调用的其余代码 | 3.879416 | 内存操作 | `io.hyperraft.server.write.GroupWrites.receipt` |
| 1.1 | 编码字节的其余工作（共用方法） | 1.325715 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | 准入方法未观测的内部工作 | 0.601444 | 内存操作 | `io.hyperraft.server.write.PendingWrites.admit` |
| 1.1 | 生产写入准入的其余工作 | 0.159188 | 内存操作 | `io.hyperraft.server.write.WriteCompletionTracker.submit` |
| 1.1 | 客户端提交入口的其余工作 | 0.147115 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.submit` |
| 1.1 | GroupWrites.lambda$receipt$2 | 0.097612 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.025462 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | 占额度、创建结果对象、加入登记表 | 0.022267 | 内存操作 | `io.hyperraft.runtime.state.PendingApplyResults.reserve` |
| 1.1 | 写出请求字段 | 0.017836 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | 进入本地结果预留的其余工作 | 0.017546 | 内存操作 | `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` |
| 1.1 | GroupWrites.lambda$accept$0 | 0.005328 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$accept$0` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.002498 | 未定位 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

加总校验：16511867 ns = 16511867 ns.

## HYPERRAFT 1.2  服务入口至发布队列 — 0.319 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.2 | 把请求发布到有界队列 | 0.302543 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` |
| 1.2 | GroupWrites.lambda$receipt$2 | 0.016812 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` |

加总校验：319355 ns = 319355 ns.

## HYPERRAFT 1.3  发布入口至取出完成（混合区间） — 2.341 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.3 | 跨线程操作与交接，内部未知 | 2.340541 | 线程交接 | `UNOBSERVED` |

加总校验：2340541 ns = 2340541 ns.

## HYPERRAFT 1.4  取出后至索引预留完成 — 3.389 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.4 | 检查请求与接纳的其余工作 | 1.294944 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 1.4 | 取出后整理并创建处理对象 | 1.155784 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 1.4 | LeaderAppendFlow.lambda$append$0 | 0.744960 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` |
| 1.4 | 分配索引、创建日志并绑定请求 | 0.145422 | 内存操作 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` |
| 1.4 | 未被方法探针覆盖的时间 | 0.025567 | 未定位 | `UNOBSERVED` |
| 1.4 | 交给接纳处理器的其余工作 | 0.014166 | 线程交接 | `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` |
| 1.4 | ReplicaInbox.lambda$appendWork$4 | 0.008569 | 未定位 | `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` |

加总校验：3389412 ns = 3389412 ns.

## JRAFT 1.1  调用至 Disruptor 发布返回边界 — 6.165 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 1.1 | 未被方法探针覆盖的时间 | 3.058317 | 未定位 | `UNOBSERVED` |
| 1.1 | 向 Disruptor 发布请求 | 1.478671 | 线程交接 | `com.alipay.sofa.jraft.core.NodeImpl.apply` |
| 1.1 | JRaft 任务构建与结果回调 | 0.802074 | 内存操作 | `io.hyperraft.benchmark.JraftAccountReplica.append` |
| 1.1 | 编码字节的其余工作（共用方法） | 0.578944 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 1.1 | AccountCodec.lambda$encode$1 | 0.086727 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` |
| 1.1 | 写出请求字段 | 0.076907 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeRequest` |
| 1.1 | JRaft 提交适配器的其余工作 | 0.053209 | 线程交接 | `io.hyperraft.benchmark.JraftAccountLane.submit` |
| 1.1 | NodeImpl.lambda$apply$6 | 0.018590 | 未定位 | `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` |
| 1.1 | FixedAccountDriver.lambda$drive$2 | 0.011272 | 未定位 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` |

加总校验：6164711 ns = 6164711 ns.

## JRAFT 1.2  发布返回边界至日志管理器入口 — 0.000 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|

加总校验：0 ns = 0 ns.

## HYPERRAFT 3.1  账户计算 — 1.126 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | 计算账户结果、构建变更集合 | 1.058623 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | 账户执行入口的其余工作 | 0.037365 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.019482 | 未定位 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | 读取计算结果 | 0.010186 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：1125656 ns = 1125656 ns.

## JRAFT 3.1  账户计算 — 1.709 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 3.1 | 账户执行入口的其余工作 | 1.390144 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 3.1 | 计算账户结果、构建变更集合 | 0.298053 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountComputation.prepare` |
| 3.1 | AccountComputation.lambda$prepare$0 | 0.012392 | 未定位 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` |
| 3.1 | 读取计算结果 | 0.008126 | 内存操作 | `io.hyperraft.benchmark.account.AccountComputation.result` |

加总校验：1708715 ns = 1708715 ns.

## HYPERRAFT 4.1  账户状态安装 — 3.452 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 安装账户状态的其余工作 | 1.905959 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 安装共享历史记录 | 0.753612 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 加入账户回执 | 0.746596 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 创建回执历史副本 | 0.013806 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 创建事件历史副本 | 0.013247 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | 账户执行入口的其余工作 | 0.010112 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | 加入账户事件 | 0.008258 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：3451590 ns = 3451590 ns.

## JRAFT 4.1  账户状态安装 — 1.186 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 4.1 | 安装账户状态的其余工作 | 0.497983 | 内存操作 | `io.hyperraft.benchmark.account.AccountStateMachine.install` |
| 4.1 | 加入账户回执 | 0.351674 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.add` |
| 4.1 | 安装共享历史记录 | 0.282038 | 内存操作 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` |
| 4.1 | 账户执行入口的其余工作 | 0.017988 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 4.1 | 创建回执历史副本 | 0.014320 | 内存操作 | `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` |
| 4.1 | 创建事件历史副本 | 0.010887 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` |
| 4.1 | 加入账户事件 | 0.010869 | 内存操作 | `io.hyperraft.benchmark.account.OutboxHistory.addEvent` |

加总校验：1185759 ns = 1185759 ns.

## HYPERRAFT 5.1  状态安装后至执行标记 / 回调 — 2.470 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.215275 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | 结果编码的其余工作 | 1.076564 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | 写出结果字段 | 0.051680 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 结果编码与保存的其余工作 | 0.049332 | 计算 / 编码 | `io.hyperraft.runtime.state.WriteApplication.applied` |
| 5.1 | 未被方法探针覆盖的时间 | 0.048248 | 未定位 | `UNOBSERVED` |
| 5.1 | 编码字节的其余工作（共用方法） | 0.014740 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 账户执行入口的其余工作 | 0.011472 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | GroupWrites.lambda$receipt$1 | 0.002407 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$receipt$1` |

加总校验：2469718 ns = 2469718 ns.

## HYPERRAFT 5.2  执行标记至发布进度与通知 — 0.783 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.2 | 未被方法探针覆盖的时间 | 0.782640 | 未定位 | `UNOBSERVED` |

加总校验：782640 ns = 782640 ns.

## HYPERRAFT 5.3  通知发布至消费开始（含唤醒） — 0.613 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.3 | 跨线程操作与交接，内部未知 | 0.612961 | 线程交接 | `UNOBSERVED` |

加总校验：612961 ns = 612961 ns.

## HYPERRAFT 5.4  消费通知至成功判断 — 0.056 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.4 | 核对结果、任期与截止时间 | 0.047939 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.4 | 消费通知与到期收条 | 0.005324 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.4 | GroupWrites.lambda$drain$3 | 0.001492 | 未定位 | `io.hyperraft.server.write.GroupWrites.lambda$drain$3` |
| 5.4 | 消费本次通知 | 0.000904 | 线程交接 | `io.hyperraft.server.write.WriteNotice.consumed` |

加总校验：55659 ns = 55659 ns.

## HYPERRAFT 5.5  成功判断至开始派发 — 1.022 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.5 | 创建捕获当前结果的交付任务 | 0.442116 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.delivery` |
| 5.5 | 核对结果、任期与截止时间 | 0.336068 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.outcome` |
| 5.5 | 移除收条并归还额度 | 0.110781 | 内存操作 | `io.hyperraft.server.write.PendingWrites.finish` |
| 5.5 | 关闭结果和通知的其余代码 | 0.038171 | 内存操作 | `io.hyperraft.server.write.WriteReceipt.close` |
| 5.5 | 移出结果登记表、归还额度 | 0.032764 | 内存操作 | `io.hyperraft.runtime.state.PendingApplyResults.release` |
| 5.5 | 递减客户端在途计数 | 0.016156 | 内存操作 | `io.hyperraft.observability.metric.ClientObservation.inflightReleased` |
| 5.5 | 消费通知与到期收条 | 0.010876 | 线程交接 | `io.hyperraft.server.write.PendingWrites.drain` |
| 5.5 | 清除结果状态并解除登记 | 0.010027 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.close` |
| 5.5 | 执行交付回调的其余代码 | 0.007439 | 线程交接 | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.5 | 派发结果及调用方回调 | 0.007168 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.deliver` |
| 5.5 | 计数减一并保持非负 | 0.003586 | 计算 / 编码 | `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` |
| 5.5 | 未被方法探针覆盖的时间 | 0.002688 | 未定位 | `UNOBSERVED` |
| 5.5 | 复制结果字节 | 0.002549 | 内存操作 | `io.hyperraft.runtime.state.WriteApplication.bytes` |
| 5.5 | 关闭通知并移出待处理队列 | 0.000839 | 内存操作 | `io.hyperraft.server.write.WriteNotice.close` |
| 5.5 | 取消本地通知订阅 | 0.000831 | 内存操作 | `io.hyperraft.runtime.state.ApplyResultNotification.close` |

加总校验：1022059 ns = 1022059 ns.

## HYPERRAFT 5.6  派发、解码至调用方完成 — 2.225 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.6 | 记录完成时间、创建终态对象 | 1.231413 | 内存操作 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.6 | 结果解码的其余工作 | 0.422316 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.6 | 指标与服务端 Future 传递的其余代码 | 0.243917 | 线程交接 | `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` |
| 5.6 | AccountCodec.lambda$decodeResult$5 | 0.190945 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.6 | 读入结果字段 | 0.047793 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.6 | 结果解码与调用方 Future 传递的其余代码 | 0.040335 | 线程交接 | `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` |
| 5.6 | 记录结果次数和延迟指标 | 0.022488 | 内存操作 | `io.hyperraft.observability.metric.ClientObservation.completed` |
| 5.6 | 解码字节的其余工作（共用方法） | 0.012509 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.6 | 执行交付回调的其余代码 | 0.011673 | 线程交接 | `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` |
| 5.6 | 把写入状态映射为指标类别 | 0.001795 | 计算 / 编码 | `io.hyperraft.server.write.WriteCompletionTracker.result` |

加总校验：2225184 ns = 2225184 ns.

## JRAFT 5.1  状态安装后至执行标记 / 回调 — 4.272 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 5.1 | AccountCodec.lambda$encodeResult$4 | 1.284912 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` |
| 5.1 | 记录完成时间、创建终态对象 | 0.977999 | 内存操作 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` |
| 5.1 | 结果解码的其余工作 | 0.707845 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` |
| 5.1 | AccountCodec.lambda$decodeResult$5 | 0.577850 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` |
| 5.1 | 状态机推进的其余工作 | 0.413102 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 5.1 | 结果编码的其余工作 | 0.171291 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` |
| 5.1 | 写出结果字段 | 0.035032 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` |
| 5.1 | 解码字节的其余工作（共用方法） | 0.026503 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 5.1 | 编码字节的其余工作（共用方法） | 0.023462 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.encode` |
| 5.1 | 读入结果字段 | 0.021121 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readResult` |
| 5.1 | 账户执行入口的其余工作 | 0.011811 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |
| 5.1 | JraftAccountLane.lambda$submit$0 | 0.011621 | 未定位 | `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` |
| 5.1 | JraftAccountReplica.lambda$append$0 | 0.009029 | 未定位 | `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` |

加总校验：4271578 ns = 4271578 ns.

## HYPERRAFT 6.1  接纳至存储开始（准备与交接） — 10.952 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 构建日志存储任务 | 3.892582 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 6.1 | 准备存储及复制的其余工作 | 3.633193 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 6.1 | 登记可复制日志 | 1.872876 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 6.1 | 放入存储队列并通知消费者 | 1.365752 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 6.1 | 准备对端复制请求 | 0.110111 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 6.1 | 安排复制的其余工作 | 0.047771 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 6.1 | 创建存储票据与入队的其余工作 | 0.011928 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 6.1 | 检查请求与接纳的其余工作 | 0.010729 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 6.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003481 | 未定位 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |
| 6.1 | LeaderAppendFlow.lambda$persist$1 | 0.003341 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |

加总校验：10951764 ns = 10951764 ns.

## JRAFT 6.1  接纳至存储开始（准备与交接） — 5.025 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 6.1 | 分配索引、内存登记与磁盘发布 | 4.433102 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 6.1 | 未被方法探针覆盖的时间 | 0.474919 | 未定位 | `UNOBSERVED` |
| 6.1 | 请求检查与日志任务构建 | 0.106847 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 6.1 | 检查索引及日志冲突 | 0.005462 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |
| 6.1 | LogManagerImpl.lambda$appendEntries$4 | 0.004575 | 未定位 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |

加总校验：5024905 ns = 5024905 ns.

## HYPERRAFT 7.1  Leader 日志存储调用 — 1.650 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | 调用 force 等待持久化 | 0.519091 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 7.1 | 调用 FileChannel 写入 | 0.447659 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 7.1 | 打开文件、替换与关闭等其余工作 | 0.331574 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 7.1 | 写日志段的其余工作 | 0.168851 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 7.1 | FileLogStorage.lambda$new$0 | 0.058581 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 7.1 | 未被方法探针覆盖的时间 | 0.044714 | 未定位 | `UNOBSERVED` |
| 7.1 | 日志存储调用的其余工作 | 0.027276 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.append` |
| 7.1 | FileLogStorage.lambda$new$1 | 0.023529 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 7.1 | 编码日志记录 | 0.013136 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 7.1 | 编码与保存持久化元数据 | 0.012455 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 7.1 | 发布持久化状态的其余工作 | 0.003251 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1650117 ns = 1650117 ns.

## JRAFT 7.1  Leader 日志存储调用 — 1.280 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 7.1 | RocksDB 写调用（含 native 内部） | 1.136661 | 磁盘调用 | `org.rocksdb.RocksDB.write` |
| 7.1 | 编码日志并加入 WriteBatch | 0.050949 | 计算 / 编码 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` |
| 7.1 | 组织写批次的其余工作 | 0.039117 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` |
| 7.1 | RocksDBLogStorage.lambda$appendEntries$1 | 0.029051 | 未定位 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` |
| 7.1 | 组织 RocksDB 写入的其余工作 | 0.016846 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` |
| 7.1 | 未被方法探针覆盖的时间 | 0.007818 | 未定位 | `UNOBSERVED` |

加总校验：1280442 ns = 1280442 ns.

## HYPERRAFT 8.1  首次发送至对端接收 — 3.732 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 3.731523 | 线程交接 | `UNOBSERVED` |

加总校验：3731523 ns = 3731523 ns.

## HYPERRAFT 8.2  对端接收至开始存储 — 0.171 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.2 | 跨线程操作与交接，内部未知 | 0.170776 | 线程交接 | `UNOBSERVED` |

加总校验：170776 ns = 170776 ns.

## HYPERRAFT 8.3  对端日志持久化 — 1.677 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.3 | 调用 force 等待持久化 | 0.984790 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 8.3 | 打开文件、替换与关闭等其余工作 | 0.369075 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 8.3 | 写日志段的其余工作 | 0.089765 | 磁盘调用 | `io.hyperraft.storage.log.LogSegment.append` |
| 8.3 | 未被方法探针覆盖的时间 | 0.075800 | 未定位 | `UNOBSERVED` |
| 8.3 | 调用 FileChannel 写入 | 0.067088 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 8.3 | FileLogStorage.lambda$new$1 | 0.045014 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 8.3 | FileLogStorage.lambda$new$0 | 0.025907 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 8.3 | 编码日志记录 | 0.008843 | 计算 / 编码 | `io.hyperraft.storage.log.LogRecordCodec.encode` |
| 8.3 | 编码与保存持久化元数据 | 0.008288 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 8.3 | 发布持久化状态的其余工作 | 0.002300 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：1676870 ns = 1676870 ns.

## HYPERRAFT 8.4  对端落盘完成至回 ACK — 0.073 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.4 | 跨线程操作与交接，内部未知 | 0.072826 | 线程交接 | `UNOBSERVED` |

加总校验：72826 ns = 72826 ns.

## HYPERRAFT 8.5  回 ACK 至 Leader 确认 — 1.129 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.5 | 跨线程操作与交接，内部未知 | 1.129221 | 线程交接 | `UNOBSERVED` |

加总校验：1129221 ns = 1129221 ns.

## JRAFT 8.1  整段复制往返；ACK 对端未关联 — 9.457 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 8.1 | 跨线程操作与交接，内部未知 | 9.457239 | 线程交接 | `UNOBSERVED` |

加总校验：9457239 ns = 9457239 ns.

## HYPERRAFT 9.1  接纳至首次发送 — 10.975 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 构建日志存储任务 | 3.892582 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` |
| 9.1 | 准备存储及复制的其余工作 | 3.633193 | 线程交接 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` |
| 9.1 | 登记可复制日志 | 1.872876 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` |
| 9.1 | 放入存储队列并通知消费者 | 1.365752 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 9.1 | 准备对端复制请求 | 0.125345 | 网络路径 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` |
| 9.1 | 安排复制的其余工作 | 0.055704 | 网络路径 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` |
| 9.1 | 创建存储票据与入队的其余工作 | 0.011928 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 9.1 | 检查请求与接纳的其余工作 | 0.010729 | 内存操作 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` |
| 9.1 | ReplicaPeerChannel.lambda$peers$0 | 0.003481 | 未定位 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` |
| 9.1 | LeaderAppendFlow.lambda$persist$1 | 0.003341 | 未定位 | `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` |

加总校验：10974931 ns = 10974931 ns.

## HYPERRAFT 9.2  首次发送至 ACK（引用第 8 项） — 6.781 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 6.781216 | 线程交接 | `UNOBSERVED` |

加总校验：6781216 ns = 6781216 ns.

## HYPERRAFT 9.3  ACK 至提交派发 — 0.173 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 推进提交位置 | 0.171170 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 9.3 | 未被方法探针覆盖的时间 | 0.002187 | 未定位 | `UNOBSERVED` |

加总校验：173357 ns = 173357 ns.

## JRAFT 9.1  接纳至首次发送 — 7.945 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.1 | 分配索引、内存登记与磁盘发布 | 4.433102 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` |
| 9.1 | 未被方法探针覆盖的时间 | 3.395300 | 未定位 | `UNOBSERVED` |
| 9.1 | 请求检查与日志任务构建 | 0.106847 | 内存操作 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` |
| 9.1 | 检查索引及日志冲突 | 0.005462 | 内存操作 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` |
| 9.1 | LogManagerImpl.lambda$appendEntries$4 | 0.004575 | 未定位 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` |

加总校验：7945286 ns = 7945286 ns.

## JRAFT 9.2  首次发送至 ACK（引用第 8 项） — 9.457 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.2 | 跨线程操作与交接，内部未知 | 9.457239 | 线程交接 | `UNOBSERVED` |

加总校验：9457239 ns = 9457239 ns.

## JRAFT 9.3  ACK 至提交派发 — 0.060 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 9.3 | 未被方法探针覆盖的时间 | 0.060181 | 未定位 | `UNOBSERVED` |

加总校验：60181 ns = 60181 ns.

## HYPERRAFT 10.1  提交任务准备与交接 — 1.131 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 10.1 | 放入存储队列并通知消费者 | 0.801310 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 10.1 | 未被方法探针覆盖的时间 | 0.284924 | 未定位 | `UNOBSERVED` |
| 10.1 | 推进提交位置 | 0.024621 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 10.1 | 构建提交位置存储任务 | 0.011358 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 10.1 | 创建存储票据与入队的其余工作 | 0.005209 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 10.1 | 取出后整理并创建处理对象 | 0.001999 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 10.1 | OrderedStorageQueue.lambda$canCommit$0 | 0.001079 | 未定位 | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` |

加总校验：1130500 ns = 1130500 ns.

## HYPERRAFT 11.1  提交位置持久化 — 0.818 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 11.1 | 调用 force 等待持久化 | 0.429523 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 11.1 | 打开文件、替换与关闭等其余工作 | 0.220012 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 11.1 | 调用 FileChannel 写入 | 0.078548 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 11.1 | FileLogStorage.lambda$new$0 | 0.037457 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 11.1 | FileLogStorage.lambda$new$1 | 0.024504 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 11.1 | 编码与保存持久化元数据 | 0.016556 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 11.1 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005612 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 11.1 | 更新提交记录的其余工作 | 0.003310 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 11.1 | 发布持久化状态的其余工作 | 0.002018 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：817540 ns = 817540 ns.

## HYPERRAFT 12.1  提交任务准备与交接（引用第 10 项） — 1.131 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 放入存储队列并通知消费者 | 0.801310 | 线程交接 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` |
| 12.1 | 未被方法探针覆盖的时间 | 0.284924 | 未定位 | `UNOBSERVED` |
| 12.1 | 推进提交位置 | 0.024621 | 内存操作 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` |
| 12.1 | 构建提交位置存储任务 | 0.011358 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` |
| 12.1 | 创建存储票据与入队的其余工作 | 0.005209 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` |
| 12.1 | 取出后整理并创建处理对象 | 0.001999 | 内存操作 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` |
| 12.1 | OrderedStorageQueue.lambda$canCommit$0 | 0.001079 | 未定位 | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` |

加总校验：1130500 ns = 1130500 ns.

## HYPERRAFT 12.2  提交位置持久化（引用第 11 项） — 0.818 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.2 | 调用 force 等待持久化 | 0.429523 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.force` |
| 12.2 | 打开文件、替换与关闭等其余工作 | 0.220012 | 磁盘调用 | `io.hyperraft.storage.file.AtomicStorageFile.replace` |
| 12.2 | 调用 FileChannel 写入 | 0.078548 | 磁盘调用 | `io.hyperraft.storage.file.DurableFileIo$1.write` |
| 12.2 | FileLogStorage.lambda$new$0 | 0.037457 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$0` |
| 12.2 | FileLogStorage.lambda$new$1 | 0.024504 | 未定位 | `io.hyperraft.storage.log.FileLogStorage.lambda$new$1` |
| 12.2 | 编码与保存持久化元数据 | 0.016556 | 磁盘调用 | `io.hyperraft.storage.log.DurableLogMetadata.save` |
| 12.2 | LeaderReplicationFlow.lambda$advanceCommit$6 | 0.005612 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` |
| 12.2 | 更新提交记录的其余工作 | 0.003310 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.commit` |
| 12.2 | 发布持久化状态的其余工作 | 0.002018 | 磁盘调用 | `io.hyperraft.storage.log.FileLogStorage.publish` |

加总校验：817540 ns = 817540 ns.

## HYPERRAFT 12.3  持久化完成至协议线程确认 — 0.039 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.3 | 未被方法探针覆盖的时间 | 0.038232 | 未定位 | `UNOBSERVED` |
| 12.3 | LeaderReplicationFlow.lambda$advanceCommit$7 | 0.001236 | 未定位 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` |

加总校验：39468 ns = 39468 ns.

## HYPERRAFT 12.4  协议确认至账户计算开始 — 1.427 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.4 | 解码字节的其余工作（共用方法） | 0.890337 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.4 | 未被方法探针覆盖的时间 | 0.497799 | 未定位 | `UNOBSERVED` |
| 12.4 | AccountCodec.lambda$decode$3 | 0.020833 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.4 | 读入请求字段 | 0.012143 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.4 | 账户执行入口的其余工作 | 0.005442 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1426554 ns = 1426554 ns.

## JRAFT 12.1  提交至账户计算开始 — 1.569 ms

| 父区间 | 工作 | 自身墙钟 ms | 资源 | 方法 |
|---|---|---:|---|---|
| 12.1 | 状态机推进的其余工作 | 0.965251 | 线程交接 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` |
| 12.1 | 解码字节的其余工作（共用方法） | 0.407738 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.decode` |
| 12.1 | 未被方法探针覆盖的时间 | 0.148350 | 未定位 | `UNOBSERVED` |
| 12.1 | AccountCodec.lambda$decode$3 | 0.032724 | 未定位 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` |
| 12.1 | 读入请求字段 | 0.010757 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountCodec.readRequest` |
| 12.1 | 账户执行入口的其余工作 | 0.004090 | 计算 / 编码 | `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` |

加总校验：1568910 ns = 1568910 ns.
