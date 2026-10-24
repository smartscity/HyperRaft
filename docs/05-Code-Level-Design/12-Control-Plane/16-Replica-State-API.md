# S1 Replica 状态接口

Revision **R3-S1.4 · APPROVED · 状态读链路已实现并完成本批验证**。2026-10-20 用户批准 S1/S2 施工，见[实施交接](22-S1-S2-Implementation.md)。角色合法组合的唯一 owner 仍是[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)。本批只交付角色与追赶状态，切主 admission 暂为 UNKNOWN，相关 mutation 能力仍为 UNSUPPORTED；不能将状态 API 的可用误认为单次切主/恢复已交付。

## HTTP 边界

新增 `GET /api/v1/groups/{groupId}/state`，要求 `GROUP_READ`。默认返回 MGT 只读缓存及采样时间；不触发选举或协议撤销。`offset` 默认 0、`limit` 默认 50、最大 100，按 nodeId 排序，最多表示现行 Admin 上限 256 个成员；越界返回 400。
分页携带 `viewId`，缓存替换后旧 viewId 返回 `VIEW_EXPIRED`，不跨两次采样拼页。未知 Group 返回 404；已知 Group 全部不可达返回 200 和明确 UNKNOWN/coverage，不能把不可达改成“没有副本”。
冷启动尚无任何成员证据时，coverage.expected/unavailable 为 null；可列出不超过 256 个配置候选节点但不声称它们都是成员，候选更多时不展开行并明确显示“成员未知”，不能显示“没有副本”。曾观察过的成员在全部失联后仍保留 UNKNOWN 行。已取得的冲突成员集合超过 256 时显式返回 BACKPRESSURE，不截断成员证据。
当前 `/groups/{id}`、`/inventory/groups`、Node telemetry 的已有字段保持原义；不往旧 `runtimeRole` 字段塞新枚举。新 UI 使用新视图，旧 UI 继续显示原字段，不能宣称旧 UI 已符合统一角色设计。

顶层字段：

| 字段 | 类型 / 含义 |
| --- | --- |
| schemaVersion | 整数 1；未知主版本不解析为当前版本 |
| clusterId / groupId / viewId | 非空字符串；viewId 仅标识 Control 缓存快照 |
| observedAt / ageMillis / stale | UTC 字符串、非负整数或 null、布尔；年龄为来源报告的样本年龄加 Control 收到后的本地单调时间，不只按收到响应的时间计算 |
| coverage | `expected / received / unsupported / unavailable` 数量；未知为 null，不补零 |
| membership | `kind=STABLE/JOINT/UNKNOWN, configurationLogIndex, configurationDigest, committed`；成员列表仍来自有效 Membership |
| leader | `nodeId, term, evidence=OBSERVED/CONFLICTING/UNKNOWN`；这是观测，不是可复用的 quorum 证书 |
| transferAdmission | `AVAILABLE/BLOCKED/UNKNOWN, reason, blockingOperationId`；仅作按钮提示，POST 必须重新验证 |
| replicas / offset / limit / total | 副本行及分页；已移除但尚有本地实例的行保留 lifecycle 说明 |

## Replica 行

| 字段 | 可取值 / 含义 |
| --- | --- |
| nodeId / incarnation / sampleRevision / observedAt / sourceAgeMillis | 本地 Replica 身份、启动身份、单调采样序号、角色样本的 UTC 时间及来源按本机单调时钟计算的样本年龄；不支持或不可达则 null |
| role | `LEARNER / FOLLOWER / CANDIDATE / LEADER / UNKNOWN` |
| lifecycle | `PREPARED / RUNNING / STOPPING / REMOVED / FAILED / UNKNOWN`；不冒充选举角色 |
| availability / reason | `AVAILABLE / UNAVAILABLE / UNSUPPORTED / STALE / INCONSISTENT`，加类型化原因 |
| term / configurationLogIndex / configurationDigest | 该行角色所依据的本地有效版本；缺失为 null |
| eligibility | `voter / campaignEligible`，三值布尔 true/false/null；表示资格，不代表当前任期还可改投他人 |
| election | `phase=NONE/PRE_VOTE/PERSISTING/VOTING/UNKNOWN, round, votedFor, elapsedMillis`；未知值为 null |
| catchUp | `phase=SNAPSHOT_INSTALLING/LOG_CATCHING_UP/CAUGHT_UP/UNKNOWN, reason, sourceNodeId, sourceTerm, barrierIndex, matchIndex, commitIndex, appliedIndex, observedAt, samples, durability`；reason 解释缺少阶段、目标或有效样本，不能借此改写已知角色 |
| readiness | `READY / NOT_READY / UNKNOWN` 和原因；指作为 Leader 的业务服务准备度，非 Leader 为 NOT_READY/NOT_LEADER，正常 Follower 不因此标红为故障；不承诺下一次请求必然成功 |

`CANDIDATE` 本地化为“选举中”，英文为 “Candidate”。`PERSISTING` 尚未完成自投票持久化，不向外宣称已正式投票；作为 FOLLOWER 的“准备选举”阶段显示。只有当前有效 Voter、正式 round 与已持久化 term/self-vote 一致时才派生 CANDIDATE。PreVote 不改成 CANDIDATE。
`votedFor` 有值说明本任期已投票，不能把 eligibility.voter=true 解释为可在同任期再投别人。投票结果仍由 Election owner 决定。
已准备但未进入成员表、已移除的 Replica 使用 lifecycle 表达，role=UNKNOWN；移除依据为本启动曾参与或 bootstrap 成员在有效配置中消失。重启后无该历史且配置非初始时生命周期为 UNKNOWN，不猜成 PREPARED。不可达行的最后已知角色只能作为显式历史附注，不能作为当前 role。

catchUp.matchIndex 是源 Leader 对这一目标副本的确认进度；commitIndex/appliedIndex 是**目标副本自身**已知的提交/应用位置，不复制顶层 Group/Leader 的值填空。数字的解释和示例由 [catch-up flow](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)拥有。
barrierIndex 只引用本次操作固定的目标；没有活动目标时为 null，不用 Leader 最新 lastIndex 代替。此时可以展示有据可查的复制阶段和进度，但不报告 CAUGHT_UP。Leader 自身无需追赶的场景以原因 `NOT_APPLICABLE` 显示“—”，不显示成故障。
catchUp.samples 最多三项，按 `component=SOURCE_PROGRESS/TARGET_REPLICATION/TARGET_APPLY` 标识复制确认、目标复制/安装、目标应用的采样来源；每项包含 `nodeId, incarnation, sampleRevision, observedAt, ageMillis`。缺来源不伪造项；ageMillis 采用下文来源年龄加本地经过时间的规则，不能比较跨机器单调时钟。
catchUp.observedAt 是 Control 成功完成兼容性核对的 UTC 时间，不表示各分量原子采集或刚生成；新鲜度按 samples 中最老分量的年龄判断，展示来源时间。无法形成有效合并时该时间为 null，整体阶段为 UNKNOWN；仍有依据的独立数字连同各自样本展示，不把旧实例的值算作当前实例进度。

## MGT 展示约定

Group 详情的副本表默认只保留一个“角色”列；“同步状态”独立一列。沿用现有 Apple 风格、中文/英文切换；颜色辅助表达，文字和提示完整可读，不用多个 role 标签让用户自行组合。

| 默认列 | 展示规则 / 示例 |
| --- | --- |
| 节点 / Node | `node-4`；Group 由当前详情页确定，Node 详情仍按 Group 分行 |
| 角色 / Role | `Learner`、`Follower`、`选举中 / Candidate`、`Leader`、`未知 / Unknown`；Learner 提示“不能投票、不能竞选，追平后也须经过成员变更才能晋升” |
| 同步状态 / Sync status | `正在安装快照 / Installing snapshot`、`正在补日志 / Catching up logs`、`已到本次目标 / Reached target`、`未知 / Unknown`；角色不会随进度条自动改变 |
| 进度 / Progress | `已确认复制到 980 / 本次目标 1000`，下一行 `已应用到 970`；英文为 `Matched through 980 / Target 1000 · Applied through 970`；commit 在展开详情显示 |
| 采样 / Sample | 角色样本时间和年龄；进度时间不同时另标进度时间。过期显示“样本已过期”，不可达时只将最后值作为历史附注 |

点击详情可查看投票资格、目标副本 commit、各进度的技术字段、来源 Leader/term、有效配置、实例身份、采样时间与持久性说明。默认表格不再并列 `membershipRole` 和 `runtimeRole`，诊断原始字段保留在详情中。

未知必须说明**哪个信息未知以及为什么**，例如“角色未知：节点不可达”“同步阶段未知：当前版本未提供安装阶段”“样本不一致：Leader 已变化”。已知 Learner 的样本缺同步阶段时显示 `Learner · 同步阶段未知`，不能把角色也猜成 Follower 或抹成未知。
数字缺失显示“未知 / Unknown”，不显示 0；没有活动目标显示“本次目标：未设置 / No active target”，不计算完成百分比。有效数字存在但缺少阶段时可展示数字，并明确“阶段未知”；混合版本数字不能组合出“已到本次目标”。
正常 Follower 或短暂 Candidate 不标成业务故障；业务就绪按已有 readiness 语义单独解释。页面刷新、打开详情及查询恢复结果均不会触发选举、晋升或 Rebalance。

## 采样和线程所有权

1. Runtime 在已有 Replica 串行 owner 中捕获 membership、election、term、Leader 身份、复制会话和 lifecycle 的不可变观察，不从 HTTP 线程逐个读可变字段。
2. 正式投票的可见边界来自 ElectionFlow 的持久化成功事件。当前源码会在异步保存前 publish 内存 phase；新投影不得直接照抄这个 phase。持久完成或失效后再发布对应状态，旧 round 的 completion 不更新新状态。
3. State owner 提供带 incarnation/revision 的已应用进度，Replica owner 只合并已发布的不可变值，不同步调用/阻塞 State stripe。若 incarnation 不同或 applied>本次可核对 commit，相关进度为 UNKNOWN，而非修改协议状态来配合显示。
4. Catch-up 的 match/barrier 来自 Leader 复制会话，snapshot 安装阶段来自目标安装会话。Control 可以展示各自带来源的分量，但只有 Group/源 term/配置/incarnation 兼容时才能合成为 CAUGHT_UP。不存在跨节点瞬时原子快照的承诺。
5. 当前普通复制 ACK 尚不携带目标 Replica incarnation；仅有 Leader 的 match 不能证明新目标实例已追平。本批在 match>=barrier 外，还要求当前目标自身 commit>=barrier，作为独立的已持有该边界的证据。缺少该证据时返回 UNKNOWN/TARGET_PROGRESS_UNCONFIRMED，保留独立数字；这不是把 applied 加入追平门槛，也不改变 Runtime 晋升/切主规则。旧、新目标绝不只按 NodeId 混为一个实例。
6. `CAUGHT_UP` 只对应显示的固定 barrier；applied 单列。durability 为 `SYNC_CONFIRMED / NON_SYNC / UNKNOWN`，sync=false 的 ACK 不声称断电持久。缺阶段不能靠 matchIndex 小猜成“正在装快照”。

缓存、五秒合并刷新、三十秒陈旧、10,000 Group 容量沿用[只读模型](06-Management-Read-Model.md)；不为该接口创建 per-Group worker。缺一个副本只降低该行/相关聚合的可信度，不把其余已知本地样本都改成 Learner。
来源不能提供可靠的样本年龄时标 UNKNOWN；旧 volatile publication 不能因 HTTP 刚返回就变成新鲜样本。单调时间只在各自进程内计算差值，UTC 仅供人阅读，不比较不同机器的 nanoTime。Follower 已提交状态的继续 apply 或显式弱一致本地读取不受上述 Leader readiness 字段授权/禁止。
MGT 不能依赖五秒采样看到每个短暂 Candidate；操作时间线记录 owner 实际采集到的阶段并注明不完整。短暂选举不是故障告警，持续时长只能触发诊断提示；不根据一次 Candidate 样本关闭整个 Group 业务。
状态观察和 mutation 预检分离：恢复/切主使用 [Runtime 的新鲜 quorum 确认](../08-Runtime/07-Leadership-Transfer-Recovery.md)，不能复用本接口的缓存或假设所有 Node 必须在线。

## 能力与兼容

`GET /api/v1/capabilities` 返回 `replica-state-v1, transfer-ticket-v1, transfer-retirement-v1, leadership-confirmation-v1, leadership-revalidation-v1` 的 `SUPPORTED/UNSUPPORTED/UNKNOWN`，包含 Control 与各 Node 的版本覆盖；不能只看 Control 版本。
状态读能力可以逐 Node 使用；缺新 Server 字段时本行 UNSUPPORTED/UNKNOWN。切主能力则要求当前 Group 全部 Voter 及目标都满足新协议和受控入口要求，详见 [wire 升级矩阵](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)。
错误统一沿用 HTTP 错误 envelope；新读接口不改变旧响应 schema。JSON 的所有 64-bit term/index/sequence/revision 使用十进制字符串，防止浏览器 Number 超出安全整数范围；缺失必须是 null，不用 -1 或 0 冒充已知值。
只读接口和能力结果不包含 credentials、原始磁盘路径、票据秘密或授权绕过入口。权限检查在刷新/读取缓存之前执行。

## 审阅和验收

本页拥有状态 API 与 MGT 展示语义；实现及各项真实验证证据集中于[实施记录](22-S1-S2-Implementation.md)，不把未执行项标成通过。
验收包括 Candidate 持久化前后、PreVote、Joint、Learner 追平不晋升、混合采样、旧 Server、不可达、分页过期、超大 index、并发刷新和 Apple 风格中英文显示；见[验收清单](13-Lifecycle-Acceptance.md)；结果见实施记录。


## S1/S2 接入补充

`GET /capabilities?groupId={g}` 以该 Group 的 GROUP_READ 授权，返回 Control 能力开关和空 Node 列表，不要求 Cluster 权限，也不泄露全局节点清单。无 groupId 的既有接口继续要求 CLUSTER_READ。切主与 Rebalance 开关按 Control 的显式治理配置决定；不是状态读取可用就默认允许修改。

S2 新接收者在持久 admission floor 尚未满足时，显示 `PREPARED / UNKNOWN / JOIN_ADMISSION_PENDING`。即使重放中的历史配置把该 Node 列为 Voter，也不显示 FOLLOWER、CANDIDATE 或 LEADER；资格、投票隔离的 owner 见 Runtime 08。不能将其未取得的成员资格提前显示成 LEARNER。


## 核心模型一致性（2026-10-24）

`ReplicaStateSampler` 使用 `ReplicaElection.role()` 的 FOLLOWER/CANDIDATE/LEADER 结果；
CANDIDATE 从已持久化的正式 ElectionRound 派生，仍保留 PERSISTING 与 PRE_VOTE 的独立 phase。
LEARNER/UNKNOWN 继续由有效成员集合与加入隔离投影，未新增持久角色或 Admin 枚举编码。
有效配置 schema 与 `configurationLogIndex` 归 [Core Membership](../02-Core/03-Membership.md)所有；
Control desired、运行时样本与 Raft effective configuration 不互相替代。
