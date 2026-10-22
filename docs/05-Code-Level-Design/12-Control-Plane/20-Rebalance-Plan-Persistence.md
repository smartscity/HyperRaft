# S2 计划持久化、重启与结果未知恢复

Revision **R3-S2.2 · APPROVED for S1/S2 implementation · 2026-10-21**。
批准与当前实现/验证状态统一见 [S1/S2 实施记录](22-S1-S2-Implementation.md)。设计批准不代表本页能力已实现或验收通过。
本页拥有单 Control 的计划、执行意图和 Group 占用的持久生命周期；API 见 [19](19-Rebalance-Plan-API.md)，服务端 ticket/证明见 [Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)。没有外部 etcd、目录依赖、Control HA 或自动恢复选举。

## 1. 设计基线差距与对象

实施前静态基线 `8d3f348`：`FileOperationAdmissionStore` v1 只保存 admission 身份、key/fingerprint 和时间；不记录每步目标、发送、完成或解除证据。`OperationCoordinator` 的 finally 释放占用。它们不能单独提供本合同的重启保证；S2 的实现和实跑证据由实施记录维护。

| 对象 / 模式 | 唯一职责 |
| --- | --- |
| PreparedRebalancePlan / Value Object | 不可变计划；保存预览内容，不保存实时 Raft 状态 |
| RebalancePlanStore / Adapter | 计划 blob 和原子根 image、格式验证、容量及 failed 状态 |
| RebalanceExecutionIntent / State、Command | 同一 operation 的步骤生命周期、发送记录、恢复证据、消耗预算 |
| RebalancePreconditions / Policy、Specification | 区别外部依赖变化、已证明自身进展和正常采样变化 |
| GroupGovernanceAdmission | 进程内统一排他视图；从各能力持久未决意图重建，不独立拥有第二套持久真相 |

复用现有 metadata 目录锁、AtomicControlFile 强制发布和共享 managed worker；不用通用工作流引擎，不向 OperationCoordinator 堆步骤状态。所有治理入口在统一 admission 上互斥；Rebalance 内的普通切主是同一父操作的委托子动作，不自锁。文件 I/O 不进入 Raft 线程。
S2 根 image 是该能力唯一持久 admission 真相；通用 OperationRegistry 只持有可重建的查询投影，不再通过 v1 admission 文件另做一份 S2 安全决定。旧收据仅作历史，不能授权新 Start 或解锁。operationRevision 只随持久状态事件递增，正常 GET/进度采样不写 journal。

## 2. 文件与初始化

使用现有目录锁，部署固定 expectedStoreId；一个目录只有一个 Control 写入者，不支持复制目录后双活。

| 文件 | 权威内容 |
| --- | --- |
| `rebalance-store.manifest` | formatVersion=1、clusterId、storeId、feature=S2、initialized；显式启用时发布，之后缺失即故障 |
| `rebalance-plans/{planId}.bin` | 不可变完整计划与 digest；被根 image 引用才有效 |
| `rebalance-state.bin` | imageRevision、计划索引/创建 key、plan→operation、执行/恢复 key、执行意图、当前 Group guard、预算、证明和终结状态 |

三个格式统一包络：32-bit magic（manifest=`0x4852534d`、plan=`0x4852504c`、state=`0x48525354`），32-bit version=1，32-bit payload 字节数，UTF-8 JSON payload，末尾 CRC32C 覆盖全部前述字节；整数头 big endian。JSON 字段来自本页及 API schema，64-bit 值为十进制字符串。plan 另验证规范 digest；state/manifest 核对 Cluster/storeId、唯一 ID、引用完整性及单调 revision。未知主版本、损坏、截断或非法转换关闭治理，不用空集合顶替。

显式初始化先发布空 state，再发布绑定身份的 manifest，完成前不能治理；中断只可在已证实从未启用的初始化流程中续办。已有 manifest 的 state 或被引用 blob 缺失属于故障。受管理部署启动要求预期 storeId，不允许换空目录自动恢复；校验和不能发现恶意旧备份回滚，因此正常恢复禁止回滚权威目录，备份恢复须走受控维护并隔离旧发送者/旧凭据。

## 3. 原子受理与发送边界

AtomicControlFile 的顺序为同目录临时文件 → 完整写入/force → 原子 rename → force 目录；成功 completion 返回对应 owner 后才发布内存状态或发送。文件系统不支持必要语义则不能启用 S2；不退化成普通覆盖写。

1. **发布预览**：先强制发布不可变 plan blob，验证 digest；再在一个根 image 中登记计划及创建 key。先 crash 留下未引用 blob 没有效力，不能据此执行。
2. **受理执行**：异步完成有界远端预检，再在同一个串行 admission 事件内核对权限、原计划、预检对应的本地策略/库存版本、已有绑定与 Group 冲突；以一个根 image 原子写入 plan→operation、key、完整意图、当前 Group guard 和初始预算。只有强制发布成功才返回 202 或调度。稍后的远端检查仍必需；不声称本地事务冻结了所有远端。
3. **准备步骤**：先写 stepId、action、精确输入摘要、固定接收 owner、版本和 PREPARE_INTENT，再请求准备。准备只占有界 slot；没拿到 ticket 就不可能发送 Start。Prepare 丢回复时可查原 step，不能换 ID 自动重开。
4. **发出动作**：收到 ticket 后持久保存；再复核本次执行者的范围权限，强制发布 SEND_INTENT、ticket、预算和“已消耗发送名额”，成功后只尝试发送一次 Start。SEND_INTENT 但网络尚未发出就 crash，也按可能发出处理。权限撤销停止新步骤，不撤回已进入 Raft 的安全收尾。
5. **记录效果**：带 step/ticket 的完成证据与新鲜实际状态一致后，在一个根 image 内记录结果、推进预期基线和下一阶段；下一步不得先于它发送。
6. **释放**：全部旧命令已失效且在途效果已安全收敛后，将 resolution 和 guard 释放放在同一根 image。finally 只释放 worker/buffer，不能删未决 guard。

语义发送失败、发布 I/O 失败或 force/rename 结果未知都关闭该存储的新增治理；业务 Raft 继续按真实状态运行。允许读出已验证记录和故障原因；不能靠内存里“刚才成功了”继续发下一步。
单 Control 的 policy/库存更新与首次受理共享版本检查；远端变化不在本地事务中，必须由 [步骤 owner](../08-Runtime/08-Governed-Rebalance-Steps.md)在执行点检查。取消、恢复和新执行竞争同一 operationRevision，只有一个转换能持久成功。
每个 step 的发送事实单调：一旦有 SEND_INTENT，后续拒绝、取消、Resume 或重启都不能把它改回 NOT_SENT；安全终结后才可按保留规则归档。这样“可信 journal 没有 SEND_INTENT”才有明确含义，而非仅看当前 phase。

### S1 子动作与跨文件边界

普通切主仍使用 S1 journal 和 ticket。先在 S2 根 image 写父操作、Group guard、预定 S1 childId；S1 再登记子操作/发送，不能出现无父占用的子发送。S1 将结果/退休证明持久化后，S2 才复制关联证明并推进/释放。启动时取两份 journal 未决占用的并集；任一份未解除就不放行。父指针存在、可信 S1 journal 尚无子记录时，只能说明该子尚未发送，不重放父动作。
这个顺序故意容忍“多保留一个可核对的占用”，不声称两个文件可原子提交。S1 child 的 admission 委托给相同父 operation；独立人工切主仍会冲突。S1 journal 缺失/损坏按维护故障处理。

## 4. 重启流程与 crash 矩阵

启动先锁目录、验证初始化/格式/blob 引用及全部未决记录，再重建跨能力 Group guard，最后才开放新治理。不能先提供 mutation、后台再补锁。旧已验证查询可用；存储异常时治理 readiness 单独显示不可用，不把它等同 Raft 停服。
重启不自动发送 Prepare/Start/Retire/Resume/选举；已受理未完成操作显示 `INDETERMINATE · NEEDS_RECONCILIATION`，原 operationId 可查。用户显式 CHECK 后决定 Resume 或 Close/重新预览。正常 Raft 完成既有 Joint、Server 完成已持久 tombstone 的安全清理，不属于 Control 重放。

| 中断点 | 恢复事实与动作 |
| --- | --- |
| plan blob 已写，根 image 尚未引用 | 无可执行计划；启动后可回收孤儿 blob |
| execute 请求到了，根受理 image 尚未成功 | 无远端发送许可；若已验证最新根确无绑定，可再次受理同计划 |
| 根受理成功，202 丢失 | execute/GET 找回同一 operation；不能创建第二份 |
| 已准备 ticket，可信 journal 没有 SEND_INTENT | 原 Start 未由本工作流发送；可安全结束并释放本操作限制，不必等失联目标返回；可达时关闭准备 slot，否则其有界预留自行结束，后续执行仍核对实际可用性 |
| SEND_INTENT 成功，发包前 crash，或响应丢失 | MAY_HAVE_BEEN_SENT；查询/退休原 ticket，不猜“肯定没发” |
| 远端完成、Control 尚未记录 | 关联完成证据尚在则确认；证据缺失时保留历史未知，先隔离旧请求再重新预览 |
| 结果已记但未释放 / 释放 image 发布中 crash | 读取完整旧或新 image；旧状态重复核对，新状态已安全释放；不拆成两次无关联写 |
| S1 子结果落盘、S2 父未更新 | 重建父占用；只读取并关联子证据，不再切主 |

运行预算不在重启后清零。保存 startedAt、已消耗时间/次数和绝对停止时间；单调时钟只在本进程内使用。跨重启不能可靠计算剩余时间时，原 attempt 按耗尽处理；显式 Resume 才能申请新有界 attempt。候选 TTL 只用于首次受理，不撤销已接受任务。

## 5. 结果未知，如何避免重复或永久占用

**历史完成证据**和**未来失效证明**是不同字段，不存在一个模糊的 success boolean。

| 查询得到的证据 | 历史结果 | 可做什么 |
| --- | --- | --- |
| 原 ticket 的确定拒绝/未执行与退休证明 | 已知未执行 | 保持原目标、重新预检后，用户可 Resume 新步骤；不能自动重试 |
| 关联 ticket 的完成证据 + 实际配置/hosting 一致 | 已知完成 | 记账并跳过该步；显式 Resume 后续步骤 |
| 原请求已不能再生效，实际 Stable/无本地在途效果，但来源关联证据已丢失 | 可以仍未知 | 允许 CLOSE 释放占用，再按实际状态重新预览；不冒认外部变化为本计划进度 |
| 旧请求可能仍生效，或已接受 Joint/清理仍未收敛 | 未知/进行中 | 保留该 Group guard；有界查询后退出执行资源，展示具体阻塞与恢复动作 |

完整可信 journal 证明从未发送 Start 时，不必为被动 Prepare 预留等待远端“业务未执行”证明；准备协议本身不允许业务动作。存在 SEND_INTENT 时绝不能使用此捷径，哪怕 Control 怀疑当时还没发包。

CHECK/RETIRE 各有独立 30 秒、最多 20 轮观察；每轮最多定点查询原 owner、当前 Leader 和目标 Node，失败也计数。Retire 每个原 owner 在本次恢复中最多一次；其回复丢失也先查询退休高水位/新 incarnation，不循环发送。期限到后恢复尝试结束，Future、worker 和网络 inflight 释放。新用户请求可开启新的有界核对，旧 Start 永不重发。

旧 issuer 可达时用原 slot 的关闭与收敛证据；旧 Leader 不可达时，可由更高任期的新鲜 quorum、稳定配置及无未决成员变更证明隔离旧成员命令。Node 本地 create/destroy 不能用别处的 Raft 任期代替：必须得到该 Node 的退休/收敛证明，或可信重启后新 Node incarnation 和已恢复的 hosting 状态。切主未知沿 S1 契约；S2 不发起人工任期恢复。
仅 Leader 改变不构成外部硬冲突；原 transfer 已被证明失效、成员/hosting 基线未变时，可以按当前领导关系显式 Resume，不必为还原谁触发了选举重做预览。已消耗的普通切主次数仍保留，不能因此再发一次。

因此**“历史未知”本身不会永久卡住后续治理**；真正缺失隔离/收敛证据时仍须等节点恢复、正常选举或受控维护。不能同时保证任意网络分区/存储损坏下安全和固定时限解锁。没有 TTL 删锁、强制成功或丢弃未决记录的出口；不阻塞无关 Group，也不把治理限制变成业务写入开关。

## 6. 并发修改与终结

- 同 Group 的 Rebalance、人工切主、成员管理和 Drain 先竞争统一 guard；后者返回 GROUP_BUSY，不排无限队列。UI/CLI/嵌入式旧入口不得旁路。
- 运行中的自然选举/复制不需要 Control guard，但每步必须重检 term、effective/committed membership 和 owner incarnation。预览不锁 term；步骤 ticket 锁本次 term。
- 自身变更只有关联证据才推进依赖。外部硬前提变化停止新步骤，先处理旧在途命令，之后 REPLAN_REQUIRED；同节点集合改走又改回仍有不同配置 index/hosting revision。
- 多 Group 默认顺序执行；只持有当前 Group guard。进入下一 Group 前重新核对该 Group 及影响预计数量的依赖；失败/未知停批。已完成 Group 不回滚，未开始 Group 不长期占用。
- RESUME 保留计划目标/范围/切主次数，不自动认领未知变化；CLOSE 只在已安全结束时释放。完成状态还必须核实 hosted 集合和 cleanupPending，不能只看成员表。

本 Group 配置与本地 hosting 的检查是受理点的严格条件校验；整个 Cluster 的数量预测不是跨 Group 事务。Control 已知的相关变更在 dispatch 前复核并拒绝；尚未观察到的外部 Group 变化可能在本步骤受理后才发现，此时停后续步骤，已接受的照安全规则收尾。预览/结果须保留采样依据和实际差异，不宣称在没有全局锁的情况下锁住全局分布。

## 7. 容量、保留与维护

| 资源 | 拟议硬边界与耗尽行为 |
| --- | --- |
| 候选 | 最多 1,000 份，每计划/blob≤1 MiB；未受理 TTL 默认 5 分钟、最大 30 分钟 |
| 已受理意图 | 最多 128 个未归档父操作，每条运行记录≤1 MiB，根 image≤64 MiB；先达到任一上限就拒绝新 admission |
| blob 总空间 | ≤1 GiB；已接受未决计划不可淘汰；空间不足返回 PLAN_STORE_FULL |
| 步骤历史 | 每 Group 保留完成摘要和依赖，当前未决步骤及 S1 子凭据完整保留；128 条诊断事件可裁剪，不能裁剪安全证明 |
| 安全终结历史 | 默认保留 7 天；容量先满可归档已安全终结记录。回收后的 ID 只返回 NOT_FOUND，永不按旧输入重建；key 不再提供跨保留期查询承诺 |

回收先在根 image 删除可回收引用并强制发布，再删无引用 blob；不能反过来。回收 operation 时必须在同一 image 中删除对应计划的可执行索引或保留 CONSUMED 墓碑，绝不能把已绑定计划改回未受理候选；因此旧 execute 在回收后仍不能新建任务。未决记录撑满时拒绝新治理，而不是忘记旧请求。record 超限在发送前拒绝，必须为当前步骤完成/退休证据预留最大空间，已接受安全收尾不能因诊断事件挤满而丢失。
关闭时停 admission，取消未发送工作，持久保留可能已发送的步骤，释放工作资源；旧异步 completion 校验 store/operation/attempt/revision，不能推进新 attempt。存储丢失、回滚或身份冲突没有自动初始化路径；维护须停旧 Control、保全证据，逐 owner 隔离旧凭据并核实实际状态，才允许新权威目录，具体部署 runbook 属实施验收。

### 恢复 key 的保留与容量

恢复 attempt receipt 是幂等依据，不是可任意裁剪的诊断事件。保留同一父操作最近 7 天的已结束 receipt，最多 1,024 条；只有过保留期的已结束尝试可移除，未结束尝试不可移除。达到容量前拒绝新的推进/恢复 admission，显式报告存储容量；额外预留一条已安全收尾后的 CLOSE receipt，避免历史查询记录挤掉安全关闭出口。已发送步骤的完成证明空间仍独立预留。旧 receipt 过期后旧 expectedOperationRevision 依然不能触发动作；key 不承诺跨保留期查询。响应同时区分“当前 operation 状态”和“该 key 对应的恢复 receipt”，重复旧 key 不伪称受理了当前的新尝试。

`RebalanceProgress.historicalOutcome` 单调保留 UNKNOWN：特别是已隔离但结果未知的 S1 child 被 Resume 折叠后，下一步、Group 完成及 CLOSE 不能把历史改写为 KNOWN。摘要链不能替代这个可解释的历史事实。


启动还核对两份 journal：每个未释放的 S1 child 必须匹配未释放 S2 parent 记录中的确切 childId；丢失父记录、错误恢复目录或仅降级开启 S1 时启动失败，不进入无来源的占用恢复。只读预检在短暂选举/传播导致证据不可用时，使用同一阶段的最多 20 次观测和共享期限继续读取；硬版本冲突直接要求重新预览，不重复 mutation。关闭先停止准入，再等完整委托调用结束（包含子操作准备与执行之间的间隙），最后才释放元数据目录锁。

意图还保留最近一次 `RebalanceConflict`（可空）：kind/resource/field 及有界的 expected/actual 字符串。拒绝旧配置版本、hosting 版本或 inventory/policy 变化时发布；未选 Group 的诊断先去除身份和成员细节。它属于可解释的诊断，不进入 Raft 日志或票据，不参与 `safeToClose` 与 guard 释放判断，也不替代业务状态的真实采样。
