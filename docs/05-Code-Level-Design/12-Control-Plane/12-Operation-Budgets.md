# 治理操作的预算、重试与恢复

Revision R3 — **IN_REVIEW，未实现**。统一拥有 Rebalance、bootstrap、建备、切换的执行预算；不改变 Raft 日常复制/选举算法，也不把正常心跳视作有限重试任务。

## 人工切主：一次意图，一次尝试

固定目标，只发起一次有总期限的切主。只有观察到目标实际赢得选举才报告成功；明确拒绝报告原因，不自动改目标/重新提名。
发出命令后超时或响应丢失不能认定失败，报告 UNKNOWN_OUTCOME 并在预算内只读查询；此时禁止发起同 Group 的第二次冲突切主，直到查明结果。
没有 mutation 被接受且本次结束即可释放操作占用；结果未明则释放执行资源但保留可见的恢复记录，不能隐藏在永久内存锁中。
Raft 的正常选举/日志重传、持续主备流与已提交状态的必要恢复继续；不把用户的“不重试切主”理解为禁止底层协议继续工作。
逐 Group 批次建议并发 1；前一项失败或未知就停批，保留已完成项，不自动回滚或跳到下一 Group。

## 当前差距

现有 Rebalance 有同 Group 合并、全局/每 Node 并发限制、阶段停滞超时和固定轮询。
RebalanceStallGuard 在 action 改变时重新计时，无法保证整个尝试有总时限；目前没有下表全部预算。
Client 的 UNKNOWN_OUTCOME 禁止盲目重发原则保留。新增字段与策略不是当前能力。

## 建议默认值（设计值，非容量/性能实测）

| 预算 | 建议默认与硬边界 | 耗尽结果 |
| --- | --- | --- |
| plan 有效期 | 5 分钟；最大 30 分钟 | PLAN_EXPIRED，重新预览 |
| 单次建组/Rebalance/建备执行尝试 | 30 分钟；可显式配置，最大 24 小时 | DEADLINE_EXCEEDED，停止新增推进 |
| 单次切换执行尝试 | 30 秒；PRECHECK 与关键阶段使用各自更短的剩余预算 | 未关写则延后；已关写按安全恢复矩阵 |
| 无有效进展窗口 | 60 秒；切换关键路径受 <1 秒的独立目标约束 | STALLED；重复不同错误、Leader 来回变化不算进展 |
| 同一语义控制 mutation 的发送 | 一次，不自动重发；多阶段任务每个不同 step 各发送一次 | 明确失败或 UNKNOWN_OUTCOME；只查询实际结果/显式恢复 |
| 单个阶段的恢复/查询尝试 | 最多 20 次；没有成功观察也消耗预算 | RECOVERY_REQUIRED；不无限查询 |
| 普通 RPC | 最多 3 秒，取 RPC 配置、阶段剩余和总剩余的最小值 | 查询状态，不能推定 mutation 未执行 |
| 只读观察退避 | full jitter，base 100 ms，指数增长，cap 2 秒 | 受查询次数/总时间约束；不触发 mutation 重发 |
| 进度采样 | 每 Group 最多 5 次/秒，UI 合并订阅 | 返回缓存及时间，不放大后台操作 |
| Control 数据治理并发 | 最多 4 个 Group、每目标 Node 最多 1；Rebalance 超额直接拒绝 | BACKPRESSURE，无无限候补队列 |
| 跨 Cluster 切换并发 | 默认 1、最多 16 个有期限待处理意图 | 到期未执行即明确结束；不关业务门排队 |
| 单 Group 业务切换等待 | 默认不额外排队，明确返回暂不可用 | 保留现有调用 deadline；不创造无限 Future |
| Client route cache/刷新 | 最多 10,000 Group、全局 32 次刷新并发；同 Group 合并为一次 | 超额明确失败/等待于原请求预算内 |
| 单请求路由重试 | 首次 + 最多 2 次重试，仅明确未接受 | 到期/次数满返回确定错误；UNKNOWN_OUTCOME 不重发 |

撤回 R2 的 mutation 自动重试方案。显式恢复只有在查明实际结果、带 operation/stepId、参数摘要和 expected phase 的幂等契约下才可推进；没有该契约不能重发未知命令。
上层批次、Control、Admin、Transport 不得各自产生乘法重试；共享同一 deadline，实际每次语义发送都计数。网络分片/协议重传不产生新的业务操作。
控制面轮询状态不应触发业务写重试。备用日志批次的传输重试依 cursor 去重，不等于对用户业务命令再次执行。

## 什么叫有效进展

只有连续 durable/applied cursor 增加、成员变更完成一个协议阶段、目标副本准备成功等操作 owner 认可的事实才能刷新停滞窗口。
错误码变化、观察时间更新、重新选主、重复收到同一 ACK 均不是进展。
微小进度也不能重置总 deadline；禁止在不同阶段之间来回切换逃避总时限。

预算属于 ExecutionAttempt，关联持久 operation。已执行次数、耗时预算和重试原因持久记录，Control 重启不能清零。
跨重启的时限记录需校验可信时间和已消耗预算；无法可靠恢复剩余时间时视为耗尽，不能延长。
明确 Resume 可以创建新的有界 attempt（保留同一 operation/计划与既有安全阶段），必须记录发起者、旧结果和新预算；不自动递归 Resume。
计划过期后，已经发生的安全状态仍需恢复；此时只允许完成既有必要恢复，不能借 Resume 改目标或增加迁移范围。

## 释放资源与保留排他不是同一件事

执行尝试耗尽/取消/关闭后释放 worker、网络 inflight、临时 buffer 和短期观察对象；及时完成本次 Future。
持久 Group 排他意图与已提交 freeze/Joint/Activate 不能因为 UI 超时而被删除。

- 若没有任何 mutation 被接受，核对后可直接终结/释放排他。
- 若 Joint 已开始，交回本地 Membership owner 收敛，阻止冲突的新操作；可明确恢复同一 intent。
- 若 A 已冻结但未授予 B，按主备协议恢复 A 或继续交接。
- 已授予 B 只能向前恢复；不能为了释放锁自动激活 A。

显示 NEEDS_RECOVERY 与阻塞事实，保证不会由一个无人知晓的内存锁永久卡住。
无需等待治理恢复的正常 Group 读写继续依赖其实际 Raft/写权限状态；禁止把一次 Rebalance 失败等同于 Group 不可用。

## 资源生命周期与故障

共享 ExecutorFactory/ManagedExecutor 和 bounded mailbox；不建 per-Group pool。
网络/存储异步完成回到状态 owner；旧实例/epoch/attempt 的 completion 不能推进新操作。
关闭先停 admission，再排空或明确结束已接受工作，保存可恢复阶段；不丢失已承诺的操作。
源/目标复制的 pin、暂存文件、字节配额有明确 owner；清理失败展示 cleanupPending，但不能删除唯一恢复基线或永久安全记录。

测试必须覆盖 retry storm、抖动、持续微进度、阶段来回变化、restart、shutdown、容量满和已提交 mutation 的响应丢失，见[验收清单](13-Lifecycle-Acceptance.md)。
