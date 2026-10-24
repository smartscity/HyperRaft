# 治理操作的预算、重试与恢复

Revision R3 — **S1/S2 已批准实施，其余生命周期能力仍 IN_REVIEW**。实际实现和验证边界见 [实施记录](22-S1-S2-Implementation.md)。统一拥有人工切主、Rebalance、bootstrap、建备、切换的执行预算；不改变 Raft 日常复制/选举算法，也不把正常心跳视作有限重试任务。

## 人工切主：一次意图，一次尝试

固定 Group 与目标，只发起一次有总期限的切主。只有新鲜实际状态观察到目标赢得选举才报告成功；明确拒绝报告原因，不自动改目标/重新提名，也不在 NOT_LEADER 后重新发送。
若发送前已观察到目标是 Leader，返回 SUCCEEDED 并注明 ALREADY_LEADER、发送次数为 0；不伪称这次操作触发了选举。
目标必须是有效 Voter；成员变更进行中、目标不可用或观察不完整时，不发送命令。Learner 必须先经独立成员变更晋升，人工切主不暗中晋升。
当前 Leader 的 Runtime 固定本次 barrier，目标追赶到该位置后只发送一次选举触发；目标通过正常选举获得 quorum 才能成为 Leader。实际 Leader 与业务服务就绪分开报告，成功不保证随后永远由该目标领导。

发出命令后超时或响应丢失不能认定失败；现行 Operation API 用 INDETERMINATE 表示 UNKNOWN_OUTCOME，不另加同义顶层状态。禁止重发 Start/选举触发；在剩余预算内允许一次撤销旧凭据收尾和只读查询，撤销不能发起选举。
尚无旧意图失效证明时禁止同 Group 冲突切主。源/目标退休收据或更高任期 Leader/quorum 证明可解除排他，历史结果仍可未知；看到一个 Leader 或等过一个本地 timeout 均不足。详细合同由 [Control 17](17-Leadership-Transfer-Operations.md)和 [Runtime 07](../08-Runtime/07-Leadership-Transfer-Recovery.md)拥有。
未发送时可安全取消；发送后取消/关闭只停止后续控制推进，不撤回已进入 Raft 的触发，不承诺“取消成功所以不会再变主”。未能证实终结时保留 INDETERMINATE。
Control 重启后不重发未知命令，也不把预算清零；通过原 operationId 查记录、只读核对。现行恢复记录要求另一个 new-key reconciliation 的行为不作为 S1 的恢复契约。
没有 mutation 被接受且本次结束即可释放操作占用；结果未明则释放执行资源但保留可见的恢复记录，不能隐藏在永久内存锁中。
Raft 的正常选举/日志重传、持续主备流与已提交状态的必要恢复继续；不把用户的“不重试切主”理解为禁止底层协议继续工作。
逐 Group 批次建议并发 1；前一项失败或未知就停批，保留已完成项，不自动回滚或跳到下一 Group。

## 实施前基线与当前边界

实施前的 LeadershipTransferFlow 固定目标/barrier，但 GroupControl.reconcileLeadership 会在 NOT_LEADER 后重试。S1 已去除这条隐式重发，改用持久意图、单次 ticket 和独立的有限观察/恢复预算。
旧 RebalanceStallGuard 只在 action 改变时重新计时，不能单独保证总期限；S2 使用同一 ExecutionAttempt 的总截止时间、固定追赶目标和每阶段观察上限。尚未完成的 API、整仓回归和验收不能据局部测试宣称通过；细目只在实施记录维护。
Client 的 UNKNOWN_OUTCOME 禁止盲目重发原则保留。bootstrap、建备与跨 Cluster 切换预算仍是后续设计，不属于本轮实现授权。

## 建议默认值（设计值，非容量/性能实测）

| 预算 | 建议默认与硬边界 | 耗尽结果 |
| --- | --- | --- |
| plan 首次执行有效期 | 5 分钟；最大 30 分钟；S2 已受理任务改由执行期限约束 | 未受理候选过期为 PLAN_EXPIRED，重新预览；不重发已受理任务 |
| 人工切主准备票据 | 仅在原推进期限内有效，最多 20 秒；仅预留、不发选举 | 过期拒绝 execute，关闭 slot；不自动重新准备 |
| 人工切主总期限 | 从准备意图受理起 30 秒；前 20 秒准备/推进/观察，最后最多 10 秒仅撤销收尾，execute 不续期 | 历史未明为 INDETERMINATE；是否可再切由失效证明决定 |
| 显式切主恢复尝试 | 30 秒、最多 20 轮观察；CHECK/RETIRE/REVALIDATE_TERM 各自登记，不自动递归 | NEEDS_RECOVERY；释放执行资源，保留未决凭据 |
| S2 Rebalance 必要普通切主 | 计划明确每 Group 允许 0 或最多 1 次；选定后不自动换目标重试，Resume/重启不清零 | 超出许可停止新增推进；结果未知走 S1 核对/撤销，不自动触发人工任期恢复 |
| S2 非选举步骤准备 slot | 最多 30 秒，取本次剩余预算的更小值；不追加配置或改变 hosting | 关闭预留，拒绝旧 Start；不把跨节点 TTL 当失效证明 |
| S2 CHECK / RETIRE | 每次 30 秒、最多 20 轮观察，每轮最多 3 个定点；每原 owner 最多一次 Retire | 结束恢复尝试，释放执行资源，保留缺证据的 Group guard；不自动 Resume |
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

人工切主最多 20 轮只读观察，包含预检，失败观察也计数；每轮最多向源、目标、当前 Leader 三个定点发 Admin 查询，不对全部库存反复扇出。推进阶段最多用 14 轮，保留最多 6 轮给收尾；总期限和次数任一耗尽即结束。ReadIndex 内部 quorum 消息遵循已有协议资源上限，不产生 Control mutation 重试。
退避必须同时满足采样上限，多个浏览器复用同一结果，不各自启动后台轮询。自动 RETIRE 每端最多一次；REVALIDATE_TERM 只允许用户显式选择、每张恢复凭据只触发一次正常选举，不能藏在刷新/超时里。
S2 一个多 Group 计划的 ExecutionAttempt 共用总期限，默认逐 Group 并发 1，前一 Group 失败/未知则停止新 Group。全局 admission 上限仍适用，不能每开始一个 Group 就续期；这不是跨 Group 原子事务。具体行为由 [Rebalance 03](03-Rebalance.md)拥有。
上述数值是待审默认值，没有 <1 秒切主或停写保证。单次同实例选举与未来跨 Cluster 关写/交接的预算分别评价。
S2.2 的 HTTP/存储/远端 slot 容量分别由 [API 19](19-Rebalance-Plan-API.md)、[持久化 20](20-Rebalance-Plan-Persistence.md)、[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)拥有；这些是设计上限，不是容量实测。历史未知可在旧请求失效且效果收敛后安全结束；本地 timeout 仍不能清除排他。
尤其是 REVALIDATE_TERM：30 秒限制控制尝试的等待和执行资源，不保证业务在 30 秒内恢复。正式选举开始后不能回滚已持久化的 term/vote；若多数派随后失联，写入恢复取决于真实 Raft 故障收敛，详见 [Control 恢复的写入影响](17-Leadership-Transfer-Operations.md)。

撤回 R2 的 mutation 自动重试方案。显式恢复必须先查明所推进阶段的实际状态，或取得旧动作失效证据，并带 operation/stepId、参数摘要和 expected phase；不能重发未知命令。S1 的撤销/任期隔离允许历史结果继续未知，它不属于重放原切主。
上层批次、Control、Admin、Transport 不得各自产生乘法重试；共享同一 deadline，实际每次语义发送都计数。网络分片/协议重传不产生新的业务操作。
控制面轮询状态不应触发业务写重试。备用日志批次的传输重试依 cursor 去重，不等于对用户业务命令再次执行。

## 什么叫有效进展

只有连续 durable/applied cursor 增加、成员变更完成一个协议阶段、目标副本准备成功等操作 owner 认可的事实才能刷新停滞窗口。
错误码变化、观察时间更新、重新选主、重复收到同一 ACK 均不是进展。
微小进度也不能重置总 deadline；禁止在不同阶段之间来回切换逃避总时限。

预算属于 ExecutionAttempt，关联持久 operation。已执行次数、耗时预算和重试原因持久记录，Control 重启不能清零。
跨重启的时限记录需校验可信时间和已消耗预算；无法可靠恢复剩余时间时视为耗尽，不能延长。
明确 Resume 可以创建新的有界 attempt（保留同一 operation/计划与既有安全阶段），必须记录发起者、旧结果和新预算；不自动递归 Resume。
以上多阶段 Resume 不适用于重放人工切主：原 transfer ticket 永不重新执行；CHECK/RETIRE/显式任期恢复沿 Control 17 的契约，新目标必须新 operation/ticket。
S2 区分候选首次执行期限和已受理执行期限：候选 TTL 到期不会撤销已接受任务，任务只在原 ExecutionAttempt 预算内继续；该预算耗尽后停止新推进，保留必要安全收尾。显式 Resume 保留同一已接受意图、重检事实与硬前提，并有新的有界 attempt；新目标/外部硬冲突须安全处理旧在途请求后重新预览，不能借 Resume 增加迁移范围。其他生命周期计划到期后的安全恢复仍按各自 owner 执行。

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
