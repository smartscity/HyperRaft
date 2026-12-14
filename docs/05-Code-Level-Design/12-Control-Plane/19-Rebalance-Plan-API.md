# S2 计划 API 与规范摘要

Revision **R3-S2.2 · APPROVED for S1/S2 implementation · 2026-10-21**。
批准与当前实现/验证状态统一见 [S1/S2 实施记录](22-S1-S2-Implementation.md)。设计批准不代表本页能力已实现或验收通过。
用户已认可 [S2.1 行为](18-Rebalance-Preview-Execution-Review.md)；本页拥有 HTTP schema、摘要和兼容行为。[20](20-Rebalance-Plan-Persistence.md)拥有 Control 持久化/恢复，[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)拥有远端步骤受理与证明。本页保留 owning schema；实施同步更新 OpenAPI 和代码。

## 1. API 与身份

以下路径相对 `/api/v1`。所有请求仍使用现有认证；读取和执行分别检查权限，知道 planId 不授予执行权。HTTP body 仍最多 16 KiB；计数、term/index/revision/期限统一为非负十进制字符串，效果 delta 允许有符号十进制字符串；UUID 为小写标准形式，digest 为小写 64 位十六进制。非法字段、重复 JSON key、未知枚举、非法负值、溢出和尾随数据拒绝。

| Method / 路径 | 权限 | 输入与结果 |
| --- | --- | --- |
| POST `/rebalance/plans` | PLACEMENT_PLAN，覆盖所选全部 Group | `groupIds, constraints, transferPolicy, executionBudget`；201 返回已保存计划摘要。不是远端 mutation，不占 Group 执行锁 |
| GET `/rebalance/plans/{planId}` | PLACEMENT_PLAN，覆盖计划范围 | 200 返回计划身份、摘要、有效期、效果总览、分页计数和绑定的 operationId（若已有） |
| GET `/rebalance/plans/{planId}/groups?offset=&limit=` | 同上 | 同一不可变计划的 Group 前后对照、动作边界与依赖；1≤limit≤100 |
| GET `/rebalance/plans/{planId}/nodes?offset=&limit=` | 同上 | 同一计划的 Node 数量前后对照、临时 hosted 峰值、未知估计依据 |
| POST `/rebalance/plans/{planId}/execute` | REBALANCE_EXECUTE，覆盖全部计划范围 | `planRevision, digest`；首次受理 202，重复受理返回 200 与原 operationId，不重新调度 |
| GET `/operations/{operationId}` | OPERATION_READ | 现有 OperationView 加可选 `rebalance` 详情，读取本地记录；不会发送推进、撤销或选举请求 |
| GET `/operations/{operationId}/rebalance/groups?offset=&limit=&operationRevision=` | OPERATION_READ，覆盖父操作 | 分页返回每 Group 运行结果；可选 revision 不等于当前版本时返回 409 VIEW_CHANGED，不能拼接为同一时刻的状态 |
| POST `/operations/{operationId}/rebalance-recovery` | CHECK：OPERATION_READ；RETIRE/CLOSE：OPERATION_CANCEL；RESUME：REBALANCE_EXECUTE | `expectedOperationRevision, action=CHECK/RETIRE/RESUME/CLOSE`；202 返回同一父 operation 和有界 recoveryAttemptId；重复 key 返回原恢复尝试 |
| DELETE `/operations/{operationId}` | OPERATION_CANCEL | 保留现有入口；S2 只登记取消和停止后续推进，已发送步骤仍需取得安全结束证据 |

所有 POST 要求唯一 `Idempotency-Key`，仍为 1–128 字符；新 S2 DELETE 同样要求 key 和 `expectedOperationRevision`，缺少时返回 UPGRADE_REQUIRED。全部分页 offset≥0、1≤limit≤100。恢复 action 均须 OPERATION_READ，另加表中对应修改权限；权限检查覆盖全部范围，不能只检查分页所见 Group。计划创建使用精确且非空 Group 列表，最多 128 个；约束键仅限 Placement 支持的 allowed/excluded Node 和既有 failure-domain 条件，不接受浏览器指定目标成员来绕过规划。省略可选值时由服务端填入默认值并固化在计划中。

创建 key 在 principal/Cluster/动作内唯一：同 key 同规范请求返回原计划；输入变化 409。execute 的唯一性更强：**一个 planId 永远只能绑定一个 operation**，换用户或换 key 也不能重复执行；有权限者取得同一 operation。相同 key 不能绑定别的计划。单 Group 也是完整计划，不从整批中切片执行。
已受理计划的重复 execute 先核对身份/输入/权限和既有绑定，不再以已过期或当前状态变化为由启动新任务。首次受理失败不消费计划的唯一执行名额；在原有效期内、条件恢复后，用户可再次显式提交。网络响应丢失时客户端可重取计划/operation；HTTP 幂等重提交只查询或创建那一个持久 admission，不能触发第二次远端发送。

## 2. 不可变计划 schema

启用[单集群三机房](../../03-Configuration/13-Topology-And-Protection.md)时，`policyVersion` 取
`3v2l-three-zone-v1-` 加 `hyperraft-three-zone-placement-v1` 域下的规范 SHA-256。
输入为 revision、按 NodeId 映射的 [region, zone, host] 和按 GroupId 映射的 region 与排好序的 zones。
整个清单参与绑定，该字段不能单独证明某个 Group 已启用保护。
执行准入、步骤复核及 RESUME 按当前清单复算，漂移返回 `REPLAN_REQUIRED`。
未配置时保留 `3v2l-v1`。现有计划字段、v1 编码、幂等键和存储格式不变。

`PreparedRebalancePlan v1` 的下列字段全部参与 digest；digest 本身、后来的可执行性查询结果和运行状态不参与。planRevision 首版固定 `"1"`；任何目标、预算或授权效果变化都创建新 planId，不就地改 revision。

| 字段 | 内容 / 不变量 |
| --- | --- |
| schemaVersion / planId / planRevision | `"1"`、服务端生成 UUID、`"1"` |
| clusterId / creatorId / createdAt / expiresAt | 绑定身份；时间为 UTC epochMillis 字符串，expiresAt 仅限制首次受理 |
| scope / groupOrder | 精确 Group 集合和逐 Group 顺序；集合排序，顺序数组保留规划顺序 |
| plannerVersion / policyVersion / constraints | 明确算法和相关策略版本；未知必需约束不能生成可执行计划 |
| dependencies | 每 Group Stable configurationLogIndex/digest；相关 Node 的 hostingVersion、库存/标签版本及角色数量基线；各项来源、覆盖和样本时间 |
| targets | 每 Group 目标 Voter/Learner、准备/清理节点、允许的中间变化；集合互斥且确定排序 |
| transferPolicy | 每 Group 上限 0 或 1、候选集合与选择顺序；次数在整个计划内累计，Resume 不清零 |
| executionBudget | 总期限、停滞/观察上限、并发、首次执行 TTL；均为已校验范围内的固化值 |
| effects | 每 Group 前后变化、每 Node 数量前后值/差值、峰值、条件性写入影响、未知成本及依据 |
| eligibility | `EXECUTABLE/DRAFT_BLOCKED`、生成时硬阻塞原因；草稿仅供查看，修复硬信息缺失后需生成新计划 |

快照/日志实际路径和实时 lag 不锁定为执行脚本。当前有依据的离线/资源不足可作为 `temporarilyBlocked` 展示，不改已保存 digest；硬身份、配置或效果基线缺失则只能出草稿。执行前重检才决定此刻能否开始，不把预览时健康作为容量预留。

`hostingVersion` 见 [Storage hosting v2](../05-Storage/06-Replica-Hosting-Catalog.md)；Node/Replica 的运行 incarnation 是每个步骤的新鲜前置条件，不因一次正常进程重启就抹掉未变的持久基线。重建/回滚本地存储身份不属于普通重启。

## 3. canonical-plan-v1

摘要为 SHA-256：UTF-8 `hyperraft-rebalance-plan-v1` + 一个 `0x00` + 下述规范值编码。它校验内容，不是签名或授权。

- 值 tag：null=`0x00`；false=`0x01`；true=`0x02`；字符串=`0x03` + uint32 字节数 + UTF-8；数组=`0x04` + uint32 项数 + 各项；对象=`0x05` + uint32 键数 + 各键字符串/值。uint32 big endian。
- 对象键按 UTF-8 无符号字节序排序；数组保留顺序。成员集合/Group 集合在 schema 归一化时排序并拒绝重复，不能由编码器把有顺序的候选或 Group 执行数组重新排序。
- 无 JSON number；整数使用无前导零的十进制字符串，零为 `"0"`，禁止 `+1`/`-0`；只有 delta 字段允许负数。64-bit 字段按各自非负/有符号 long 范围校验。严格 UTF-8，禁止不配对 surrogate、非法编码和 ID 中控制字符；不对身份做 Unicode 自动归一化。
- 所有 schema 字段都有确定 presence；optional 使用 null，不将缺字段、空字符串和 null 混为一谈。未知字段/主版本不参与猜测式兼容，拒绝执行。
- plan 文件最大 1 MiB，规范编码也不得超 1 MiB；深度≤16、单个身份/文本≤1,024 UTF-8 bytes。超限要求缩小范围，不能裁掉安全字段后计算摘要。

create 请求 fingerprint 使用同一编码、独立域 `hyperraft-rebalance-create-v1`，只含规范化请求字段，不含生成的 planId/时间。执行和恢复 fingerprint 分别使用独立域，包含目标 ID、全部输入和动作类型。服务端总是从自己的持久计划重算摘要，不接受 UI 的 target 或自证 digest。

## 4. 可解释的结果与恢复

沿用顶层 `PENDING/RUNNING/CANCEL_REQUESTED/SUCCEEDED/FAILED/CANCELLED/INDETERMINATE`，不增加同义顶层 UNKNOWN_OUTCOME。新增可选详情：

| 字段 | 语义 |
| --- | --- |
| planId / planDigest / operationRevision / executionAttemptId | 固定计划和可比较的当前执行版本；operationRevision 每次持久状态改变递增 |
| phase | `ADMITTED/EXECUTING/NEEDS_RECONCILIATION/READY_TO_RESUME/REPLAN_REQUIRED/FINISHED` |
| groups | 顶层返回已完成、当前、未开始、cleanupPending 的数量与当前 Group 摘要；逐组详情走分页子路由，计数与完整 scope 一致 |
| unresolvedStep | stepId、动作、固定目标、`NOT_SENT/MAY_HAVE_BEEN_SENT/ACCEPTED_PENDING/CONFIRMED/FENCED`、原 owner、原因与证据时间 |
| historicalOutcome | `KNOWN/UNKNOWN`；不因释放治理限制而把历史未知改为失败或成功 |
| admission | `HELD/RELEASED`、被哪张未决凭据/哪个 owner 阻塞；业务是否可写另取实际 Raft 状态 |
| recovery | 可选 action 列表、每项前置条件、最近尝试结果、次数/期限；不能只给 retryable=true |
| effects | 保存的预计效果与最新实际值并列；不覆盖原预览 |

恢复 action 的精确定义：

1. **CHECK**：有界查询当前 owner、原 ticket、实际配置/hosting；保存证据，不发送业务 mutation、撤销或选举。
2. **RETIRE**：仅关闭尚可能生效的原步骤 ticket，再核对已接受效果；不改目标、不补发原动作、不撤回已提交配置。一次恢复尝试每个原 owner 最多发一次。
3. **RESUME**：必须没有未解决在途命令、原计划硬依赖仍有效，需要推进基线的成员/hosting 变化均可归属于本操作；自然日志/Leader 变化按 S2.1 重检，不要求证明由本操作造成。显式创建新有界 executionAttempt，跳过已完成步骤。确定未执行的失败步骤可重新准备一个新 step；未知步骤不能重放，已消耗的切主名额不能重置。
4. **CLOSE**：仅当全部旧命令无未来效力且已接受效果已安全收敛，终结原计划/释放其 Group 占用；已发生变化不回滚。历史可保留 UNKNOWN，后续基于真实状态重新预览。它不是“强制解锁”。

expectedOperationRevision 不匹配返回 409 和最新 revision；同 key 的已受理恢复先返回原 attempt，不因其自身推进而误报版本冲突。每父操作最多一个活跃执行/恢复 attempt。新 key 或刷新页面不能启动并行恢复；GET 无副作用。任期恢复仍由 S1 独立入口、人工提示与权限控制，S2 action 中没有 REVALIDATE。

## 5. 错误、升级与保留

| HTTP / code | 含义与动作 |
| --- | --- |
| 400 INVALID_PLAN_INPUT | 类型、长度、未知字段、摘要编码不合法 |
| 403 FORBIDDEN | 缺计划范围权限；不泄漏其他范围内容 |
| 404 PLAN_NOT_FOUND / OPERATION_NOT_FOUND | 未知或已超过保留期；绝不按 ID 重建执行，也不能据此解除远端排他 |
| 409 REPLAN_REQUIRED | 旧/新依赖差异，重新预览或按证据恢复；不静默重算 |
| 409 GROUP_BUSY / NEEDS_RECONCILIATION / REVISION_CONFLICT / OPERATION_CONFLICT | 返回可见 blockingOperationId（权限允许时）和具体恢复条件；不无限排队 |
| 409 KEY_CONFLICT / PLAN_MISMATCH | key 输入或已保存计划不一致 |
| 410 PLAN_EXPIRED | 尚未受理的候选已过首次执行期限 |
| 429 BACKPRESSURE / PLAN_STORE_FULL | 尚未受理；缩小范围或等待现有工作释放容量 |
| 503 CAPABILITY_NOT_AVAILABLE / EVIDENCE_UNAVAILABLE / GOVERNANCE_STORE_UNAVAILABLE | 必需版本/证据能力不满足，或存储不能可靠写入；禁止降级发送 |

已发送请求的 timeout 不返回“可以放心重试原动作”；尽量返回持久 operationId 和 INDETERMINATE。HTTP 连接丢失时按 planId/key 查原 admission。审计发送失败先停止推进，执行真相以持久 journal 为准，审计不是受理或完成证明。

S2 启用后，旧无绑定参数 `POST /groups/{id}/rebalance` 返回 409 `UPGRADE_REQUIRED`，不适配成“现场重新预览然后执行”。旧 GET placement/preview 仍可诊断，不能用来执行。MGT/CLI 一同升级；未适配的 Drain/独立成员管理入口暂停相关 mutation，不绕过受控步骤。wire/混合版本门禁见 [Transport 06](../06-Transport/06-S2-Governed-Admin-Wire.md)。
候选过期和终结记录保留由 [20](20-Rebalance-Plan-Persistence.md)定义。旧 plan 被清理后同一 ID 不能再次执行；服务器永不从 execute body 恢复一份计划。


## 已实现响应与界面细节

- 当前 operation 详情位于可选 `rebalance` 字段；`journalUpdatedAt` 是持久记录更新时间，不充当远端采样时间。逐组分页的 `actual.observedAt` 来自对应已归属步骤或 Group 完成时的实际采样（包括无须迁移的完成），缺少时 actual=null；不能把计划 before 冒充最新实际值。
- 逐组状态区分 COMPLETED、CURRENT、INCOMPLETE 与 NOT_STARTED；有过步骤但未完成就关闭的 Group 记为 INCOMPLETE，计数单列。关闭意味着已安全解除治理限制，不表示达成原计划或撤销所有效果。
- operation 分页可传 `operationRevision` 固定一次视图；变化返回 `409 VIEW_CHANGED` 和 actualRevision。取消/恢复版本冲突返回 `REVISION_CONFLICT` 和 actualRevision，客户端刷新后由用户重新决定。
- `requestedRecoveryAttempt` 返回该 key 的原始 receipt；当前 operation 仍表示最新状态，二者不能混为“重复执行成功”。
- 对已解除限制的 operation，以当前 revision 和新 key 请求恢复仅返回 200 当前记录，不创建新 attempt；已有 key 仍返回原 receipt。旧 revision 仍须拒绝，不能把终结记录重新激活。
- MGT 从显式点击创建保存的预览；读取/刷新页面不生成新计划。执行携带固定 revision/digest；执行响应未知时只查询该 plan 的绑定，再读取原 operation，不自动发第二次执行。恢复按钮均为显式确认，不能由轮询触发。
- 已经安全隔离、但历史成员/hosting 结果未知的步骤只提供检查、退休与关闭，不提供无法合法继续的 RESUME。S1 子操作的历史未知可保留到后续继续/关闭，已消耗的切主次数不重置。
- 依赖冲突返回 `conflict={kind,resource,field,expected,actual}`，每次只报告首个已观测冲突，值均为有界字符串；配置 index 不转浮点数，成员/托管集合用摘要比较。未选 Group 的信息隐藏为 inventory 依赖指纹。它是拒绝时的样本，不承诺诊断后状态保持不变。
- 执行期间的最近冲突随 operation 持久保存，MGT 单独展示；清除治理限制仍须原证明契约，诊断字段不授予恢复权限。可读取的占用操作通过 `blockingOperationId` 提供链接，跨范围不可读的占用不泄漏身份。
