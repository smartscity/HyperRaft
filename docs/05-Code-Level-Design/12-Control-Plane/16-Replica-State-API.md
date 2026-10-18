# S1 Replica 状态接口

Revision **R3-S1.2 · IN_REVIEW · 未实现**。用户已明确认可保留 `CANDIDATE`，控制台显示“选举中”；本页补齐只读 API 和采样契约。角色合法组合的唯一 owner 仍是[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)。

## HTTP 边界

新增 `GET /api/v1/groups/{groupId}/state`，要求 `GROUP_READ`。默认返回 MGT 只读缓存及采样时间；不触发选举或协议撤销。`offset` 默认 0、`limit` 默认 50、最大 100，按 nodeId 排序，最多表示现行 Admin 上限 256 个成员；越界返回 400。
分页携带 `viewId`，缓存替换后旧 viewId 返回 `VIEW_EXPIRED`，不跨两次采样拼页。未知 Group 返回 404；已知 Group 全部不可达返回 200 和明确 UNKNOWN/coverage，不能把不可达改成“没有副本”。
当前 `/groups/{id}`、`/inventory/groups`、Node telemetry 的已有字段保持原义；不往旧 `runtimeRole` 字段塞新枚举。新 UI 使用新视图，旧 UI 继续显示原字段，不能宣称旧 UI 已符合统一角色设计。

顶层字段（名字是拟议 HTTP 合同，不是当前代码）：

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
| nodeId / incarnation / sampleRevision / sourceAgeMillis | 本地 Replica 身份、启动身份、单调采样序号及来源按本机单调时钟计算的样本年龄；不支持或不可达则 null |
| role | `LEARNER / FOLLOWER / CANDIDATE / LEADER / UNKNOWN` |
| lifecycle | `PREPARED / RUNNING / STOPPING / REMOVED / FAILED / UNKNOWN`；不冒充选举角色 |
| availability / reason | `AVAILABLE / UNAVAILABLE / UNSUPPORTED / STALE / INCONSISTENT`，加类型化原因 |
| term / configurationLogIndex / configurationDigest | 该行角色所依据的本地有效版本；缺失为 null |
| eligibility | `voter / campaignEligible`，三值布尔 true/false/null；表示资格，不代表当前任期还可改投他人 |
| election | `phase=NONE/PRE_VOTE/PERSISTING/VOTING/UNKNOWN, round, votedFor, elapsedMillis`；未知值为 null |
| catchUp | `phase=SNAPSHOT_INSTALLING/LOG_CATCHING_UP/CAUGHT_UP/UNKNOWN, sourceNodeId, sourceTerm, barrierIndex, matchIndex, commitIndex, appliedIndex, observedAt, durability` |
| readiness | `READY / NOT_READY / UNKNOWN` 和原因；指作为 Leader 的业务服务准备度，非 Leader 为 NOT_READY/NOT_LEADER，正常 Follower 不因此标红为故障；不承诺下一次请求必然成功 |

`CANDIDATE` 本地化为“选举中”，英文为 “Candidate”。`PERSISTING` 尚未完成自投票持久化，不向外宣称已正式投票；作为 FOLLOWER 的“准备选举”阶段显示。只有当前有效 Voter、正式 round 与已持久化 term/self-vote 一致时才派生 CANDIDATE。PreVote 不改成 CANDIDATE。
`votedFor` 有值说明本任期已投票，不能把 eligibility.voter=true 解释为可在同任期再投别人。投票结果仍由 Election owner 决定。
已准备但未进入成员表、已移除的 Replica 使用 lifecycle 表达，role=UNKNOWN；不可达行的最后已知角色只能作为显式历史附注，不能作为当前 role。

## 采样和线程所有权

1. Runtime 在已有 Replica 串行 owner 中捕获 membership、election、term、Leader 身份、复制会话和 lifecycle 的不可变观察，不从 HTTP 线程逐个读可变字段。
2. 正式投票的可见边界来自 ElectionFlow 的持久化成功事件。当前源码会在异步保存前 publish 内存 phase；新投影不得直接照抄这个 phase。持久完成或失效后再发布对应状态，旧 round 的 completion 不更新新状态。
3. State owner 提供带 incarnation/revision 的已应用进度，Replica owner 只合并已发布的不可变值，不同步调用/阻塞 State stripe。若 incarnation 不同或 applied>本次可核对 commit，相关进度为 UNKNOWN，而非修改协议状态来配合显示。
4. Catch-up 的 match/barrier 来自 Leader 复制会话，snapshot 安装阶段来自目标安装会话。Control 可以展示各自带来源的分量，但只有 Group/源 term/配置/incarnation 兼容时才能合成为 CAUGHT_UP。不存在跨节点瞬时原子快照的承诺。
5. `CAUGHT_UP` 只对应显示的固定 barrier；applied 单列。durability 为 `SYNC_CONFIRMED / NON_SYNC / UNKNOWN`，sync=false 的 ACK 不声称断电持久。缺阶段不能靠 matchIndex 小猜成“正在装快照”。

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

本页补齐原 S1-API 的字段、owner、采样边界和升级行为，状态为待审，不表示代码已有该接口。
验收包括 Candidate 持久化前后、PreVote、Joint、Learner 追平不晋升、混合采样、旧 Server、不可达、分页过期、超大 index、并发刷新和 Apple 风格中英文显示；见[验收清单](13-Lifecycle-Acceptance.md)，全部 NOT_RUN。
