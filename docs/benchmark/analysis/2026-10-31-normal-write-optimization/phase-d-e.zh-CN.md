# Phase D/E：持久化与准入评审，不再叠加未经证实的改动

**保留缓存基线；不新增持久化格式、常驻 WAL 句柄或忙自旋优化。** 这是明确的“不改”结论，不是给未实施方案标性能通过。[Phase C 调度试验](phase-c-scheduler.zh-CN.md)已单独否决；现有批处理配置与固定到达率的适用性进入 Phase F 验证。

以下数字均来自 Actions 41183719936 的缓存 BASELINE（EPYC 7763），不混用此前 EPYC 9V45 作业。[实际存储操作审计](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/storage-windows.json)与[完整十二阶段数据](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/comparison.json)均可追溯原始事件。

## D：哪里好、哪里不好、怎样更优

| 位置 / 机制 | 实测与判断 | 决策 |
|---|---|---|
| WAL 批处理 | 31,664 条请求 / 13,633 个 Leader append 批，均值 2.323 条；配置上限 32 不等于实际平均 | 已有批处理有效，但空间需要固定工作量实验；Phase F 对比上限 1/32，仍用零额外等待 |
| Commit 合并 | 2,863 次提交操作，约每 11.06 条完成请求一次；源码取当前可提交的最高 index，未变化的 commit 不重复写 | 不能说“每请求一次 commit force”；不增加固定等待来制造更大批次 |
| append 操作 | 操作均值 2.594 ms，其中 force 区间 1.841 ms、其余 0.752 ms | force 仍明显；其余时间不全是 open/close，更不能全部称为 CPU |
| commit 操作 | 操作均值 2.012 ms，其中 force 1.409 ms、其余 0.602 ms | 与按请求加权的第 11 项 2.162 ms 是不同口径 |
| 第 10/11 项 | 请求均值 0.286 / 2.162 ms，已与第 12 项重叠 | 不能再次相加当作全程收益 |
| 读写锁放大 | Phase B 已让稳定身份的已提交缓存命中绕过长 I/O 锁；冷读仍受保护 | 保留缓存；不直接删除保护截断、快照和文件回收的锁 |

本轮每个 append 实际包含 DATA、METADATA、DIRECTORY 三次 force；每个 commit 包含 METADATA、DIRECTORY 两次。调度试验中 commit 变多，但 append 批次变大，Leader 总 force/请求反而下降。因此“提交次数更多 → 总磁盘工作更多 → 性能更差”这条归因不成立。

[当前恢复契约](../../../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)以持久化元数据作为已接受日志上界和已提交前缀：先 force WAL，再发布 lastIndex；commit 发布 commitIndex；临时文件 force、原子替换、目录 force 成功后才发布内存 metadata。恢复裁剪越界尾部并回放持久 committed 前缀。截断和快照先发布逻辑边界，再清理物理文件；失败会 poison 当前存储实例。缓存从不作为恢复依据。

因此，删除 commit 持久化或目录 force 会改变现有恢复与可见性边界，不能当成本地提速技巧。若以后改格式，需要故障状态论证、迁移与兼容性审阅，而不能以 JRaft 没有同名文件为依据。

常驻 WAL channel 也不只是去掉一次 `open`：`LogStorage` 当前没有 close 生命周期，空闲 Group 不保留段文件描述符。新方案必须覆盖轮转、截断、快照、Group 删除、异常和重启的句柄归属。现有残余时间没有单独测出 open/close 的占比，不值得据此引入常驻资源复杂性。结论是“本轮证据不足，不实现”，不是“永远无收益”。

## E：准入等待主要覆盖什么

缓存基线第 1 项均值 3.511 ms：与 APPEND 槽相交 2.117 ms、COMMIT 槽 0.962 ms、READ 槽 0.096 ms、槽外 0.337 ms。这是请求窗口按槽用途的划分，槽内还包含队列、实际工作和 owner 消费完成；不能称为独占磁盘时间。post-I/O owner-return 又是槽内的子交集，不能额外相加。

| 候选 | 已有机制与风险 | 决策 |
|---|---|---|
| 增加 owner / 每 Group 线程 | Server 已共享 dispatcher 和存储执行器；owner 不执行 force；两核上三副本仍争用 CPU | 不新增线程，不扩大队列 |
| 减少 park / 忙自旋 | dispatcher 只在整轮无进展时 park 200 μs；State stripe 空队列才 park 1 ms | 不能拿准入总耗时反推 park 瓶颈；无独立收益证据，不实施 |
| 逐条 Apply 通知合并 | `CommittedApply` 已保证每 Group 最多一个排队/执行中的任务 | 不重复实现已有合并 |
| inbox 公平性 | peer/append 已交替；新增复制优先试验使准入升至 5.077 ms，全程改善不稳定 | 回滚 Phase C 试验，不继续叠加唤醒改动 |
| 编码、校验、offer、唤醒、预留细分 | 目前没有每一步独占计时 | 明确 NOT_MEASURED，不把 3.511 ms 重复填到每一步 |

Phase F 用相同请求历史、固定输入速率、全部 driver 丢弃计数、pending 高水位和 CPU/分配/GC 验证负载影响。driver 在满额前未发出的请求不是服务端拒绝；不同接受历史的延迟不能直接排名。OS 整个进程生命周期的上下文切换也不能冒充测量窗口内的全 JVM 计数。

## 验证边界

D/E 没有保留新的生产代码。C 回滚后生产主源码与已完整验证的 `5e10100` 一致，新运行的 Runtime 132 项测试通过；[证据](../../evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/rollback-check.json)区分了这次针对性检查和此前完整构建。

已有存储测试覆盖发布边界强制进程退出、部分写入/force 失败、poison 后缓存拒读、恢复、截断/快照身份和淘汰回退。这不是所有文件系统和设备掉电行为的形式证明。未实现候选不伪造性能通过；弱持久化模式 NOT_RUN。后续矩阵只使用原生持久化主口径。
