# 复制、持久化与准入：候选评审

本文是源码约束评审，**不是 Phase C–E 性能验收**。必须先完成 Phase B
同 runner 对照，再更新各候选的保留/否决结论；不能把原报告中的差额当作
这些改动可以独立获得的收益。

## Phase C：发送前等待与复制窗口

`LeaderAppendFlow.append` 在 owner 内预留连续 index，构建不可变日志批次；
随后提交异步存储并调用 `sendAppend`。符合条件的 peer 因此已经可以与
本地 WAL 并行持久化。`ReplicaStorage.complete` 在 owner 消费 ACK 前发布
本地持久化完成。这个门禁保护成功语义，不能用提前消费/提交 ACK 来绕过。

`LeaderReplicationSession` 每个有效 peer 只保留一个数据请求；超时复用
同一 requestId/term/payload。空探测可被数据替换，旧响应被身份检查拒绝。
`prepareAppend` 同时要求 peer 的 nextIndex 正好等于新批首 index。
任何条件不满足都进入 `PeerSendQueue`；`pump` 在存储槽空闲后提交读取，
完成后才能发送。这是 **peer 进度、在途请求、存储槽和 owner 消费的组合**。
原先 accepted→firstSend 的 21.122 ms 没有逐门禁记录，不能全算成单在途窗口。

| 候选 | 可能收益 | 必须新增或保留的约束 | 决策所需证据 |
|---|---|---|---|
| 多批在途窗口 | ACK 未到时继续发送连续已准备日志 | 独立 PeerInflightWindow 所有者；条数/字节双限；发送游标与确认游标分离；逐请求 term/id/区间；冲突撤销后继；快照/换届清空；本地 durable 水位仍限制 commit | 窗口饱和的持续时间、可发送但被窗口拦住的批次、ACK 尾部及重试，而不只是 ready=false 次数 |
| 冷读复用近期数据 | 减少回退读取与重复解码 | 缓存仍归 Storage；owner 不执行可能阻塞的冷读；截断/快照/换届时重新验证请求前缀 | Phase B 的读取下降是否也缩短首次发送；冷读/存储队列的残余区间 |
| 继续扩大 append/network overlap | 仅对原先没有覆盖的路径有效 | 不改变 durable ACK、term/vote 持久化、quorum 和成功边界 | 先扣除当前已存在的重叠；不能给相同机制重复记收益 |

JRaft 1.4.1 的本地依赖字节码包含 Replicator 的 inflights 队列、待处理响应队列、
请求序号和最大 inflight 配置；这证明机制存在，不证明本次负载用满了窗口。
LogManager 先检查内存日志再读存储；FSMCaller 串行应用。原生机制与适配层
回执差异分别记录，不能用“JRaft 更先进”替代关键路径证据。

## Phase D：Commit metadata 与 WAL

当前恢复边界由 `DurableLogMetadata` 和分段日志共同定义。`publish` 在
元数据保存成功后才替换 volatile metadata；append 先 force WAL，commit
推进后才通知 Apply。原子文件写入保留临时文件 force、原子替换和目录 force。
崩溃恢复以已发布边界裁剪未发布的尾部，缓存不参与恢复判定。

| 候选 | 好处与限制 | 当前安全判断 |
|---|---|---|
| 让已提交缓存读取独立于慢 I/O | Phase B 已实现候选；不减少任何 force，却可能减少锁放大 | 只在 metadata 身份与 committed/retained 边界稳定时返回；冷读保留原锁 |
| 合并连续 commit 推进 | 当前每次取可提交最高 index，已经部分合并；额外等待可能推迟全部 Apply | 不加入固定 sleep；需量化重复发布次数和请求关键路径，再决定是否修改 owner 调度 |
| 删除 commit 文件或目录 force | 可能降低单次 I/O，但改变当前恢复与成功契约 | 本轮不能直接删除；需要独立恢复状态论证和迁移设计，不以 JRaft 没有同名文件为依据 |
| 复用 WAL channel | 可能降低 open/close，但 force 仍存在 | 需增加截断、轮转、快照、关闭、失败后的句柄生命周期；仅凭第 7 项总时长不能证明值得实现 |
| 增大 append batch | 可能降低每请求 force 次数，也可能增加等待/字节驻留 | 使用现有条数、字节和等待预算；先测实际批次分布，不能把配置上限当平均批次 |

第 10/11 项在第 12 项内部；不能把三者相加。第 11 项与整个 Group 的读锁
等待可能有关，但只有同线程读区间、monitor 事件和阻塞注入实验才能支持该机制。
Phase B 的阻塞 force 并发测试检验这个关系；端到端收益仍由同 runner 实验判断。

## Phase E：Admission 与共享调度

`ReplicaDispatcher` 由 Server 的共享执行资源拥有，轮询多个 Group，整轮没有
进展才 park 200 µs。`ReplicaAgent.step` 在持久化完成前暂停普通 inbox 消费，
保留必要的协议推进。Append mailbox 有界，预留 index 发生在 owner 接纳批次时。
所以原报告第 1 项包含编码、入队、队列停留、调度和接纳，不能全部算成 park。

降低 park 或忙自旋可能增加两核托管 runner 上的 CPU 争用；新增每 Group
线程则违反现有所有权与资源边界。优先记录 admission offer/owner 接纳之间
的存储忙、排队和无进展区间，再评估共享唤醒机制。唤醒改动还必须覆盖
lost wakeup、停止/排空、满队列、多个 Group 公平性和拒绝后完成行为。

## 待补实测结论

Phase B 对照完成后，按 accepted→firstSend、第 9 项、第 12 项、第 1 项及
尾延迟重新排序。缓存、复制窗口、commit 合并、调度不能被同时修改后只跑
一次最终计时。如果无法证明某候选位于残余关键路径，应记录证据不足并不实现，
而不是为了完成阶段名称堆积复杂度。
