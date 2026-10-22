# S2.1 审阅卡：Rebalance 预览效果与执行绑定

**后续状态**：S1/S2 详细设计与实施已获批准，已接入 API/持久化/执行/MGT；当前验证见 [22](22-S1-S2-Implementation.md)。下文保留当时审阅语境，不再代表当前实现缺口或无代码授权。

Revision **R3-S2.1 · 2026-10-20 · 历史行为审阅卡 · APPROVED**。
本页是操作人员的审阅入口；[Rebalance 03](03-Rebalance.md)拥有行为契约，[Placement 02](02-Placement.md)拥有目标算法，[预算 12](12-Operation-Budgets.md)拥有期限/次数。本页不重新定义协议或 schema。

前项决定已记录：用户认可 S1.4 显式恢复，保留为最后人工手段、禁止自动触发、执行前提示写入影响。该决定不需要重审；Rebalance 也不能自动调用这个恢复动作。接口/格式施工审阅和实现授权保持独立。
**批准记录 · 2026-10-20**：用户明确“这套规则认可”，并要求继续补齐 API、计划持久化和服务端版本校验。下表四项行为均 APPROVED；当前转入 [S2.2 详细契约](21-Rebalance-Durability-Recovery-Review.md)，不重复审本卡行为，不推定接口/格式或实现已获批准。
本卡回答两个问题：**执行前能看到哪些效果；状态变化后还能不能按这份计划执行**。不写代码、不做 Benchmark，Architecture Freeze 单独确认；双人审批、多 AZ/DR 与 Control HA 后置。

## 审阅时的代码与新增设计分开

静态源码核对基线 `9a1a708`，未运行代码：Placement 已计算目标与分布/搬迁诊断，Executor 已收敛固定目标；但 HTTP 执行会重新计算 Placement，没有绑定用户曾看过的那份预览。
依据：[AdminApiHandler](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/api/AdminApiHandler.java)、[RebalanceControl](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/cluster/RebalanceControl.java)、[RebalancePlanner](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/rebalance/RebalancePlanner.java)、[PlacementDiagnostics](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/placement/PlacementDiagnostics.java)。
建议改为：生成并保存具体计划 → 用户查看 → 执行提交计划编号/版本/摘要 → 校验变化 → 按原目标执行。点击执行不会再替用户换一份目标。

## 预览应当能回答什么

| 用户要判断的事 | 页面应给出的答案 |
| --- | --- |
| 这次动哪些 Group/Node | 完整执行范围、采样时间、有效期；筛选/分页不会暗中缩小或扩大范围 |
| 哪些副本搬到哪里 | 每 Group 的 Voter/Learner 前后对照，新增/移除/晋升/降级，现存非成员副本及清理影响 |
| 均衡能改善什么 | 每 Node 副本总数、Voter/Learner 数前后变化及分布差距；只承诺数量目标，不承诺 CPU/TPS/磁盘负载改善 |
| 会不会动 Leader | 当前需要、条件性需要、或不允许切主；候选和最多一次的普通切主限制可见，不保证最终谁当选 |
| 需要多少额外资源 | 搬迁数量、临时副本峰值、并发/总期限；快照/日志路径和字节/时长仅有依据才估计，未知明确写未知 |
| 为什么现在不能执行 | 节点/成员/权限/容量/冲突等具体原因；已有故障域标签可对比，不能宣称未来多 AZ/RPO 能力已存在 |

## 一个具体例子

以下为解释用的单 Group 示例，不是实测部署。当前 G1 的 Voter 为 `node-1/2/3`，Learner 为 `node-4/5`，Leader 为 `node-1`。预览计划 P-17 的目标如下：

| 内容 | 当前 | 计划完成后 |
| --- | --- | --- |
| Voter | node-1、node-2、node-3 | node-1、node-2、node-6 |
| Learner | node-4、node-5 | node-4、node-5 |
| G1 副本位置 | node-1…5，共 5 个 | 新增 node-6、稳定移除并清理 node-3，仍为 5 个 |
| Leader 影响 | node-1 在保留集合内，当前不需要主动切主 | 若执行时待移除的 node-3 成为 Leader，需按预览已允许的条件切主；没有许可则停止推进 |

node-6 先作为 Learner 追赶，再通过成员协议替换 node-3；不能先删除 node-3 再复制。在无历史残留副本的本例中，临时 hosted 副本上限是 6，最终是 5；临时数量不等于投票多数派数量。
Node 分布页显示本次 `node-3: total -1 / voter -1`、`node-6: total +1 / voter +1`，其余不变，并与各 Node 的实际数量基线合成前后值。若只执行 G1，不显示“整个 Cluster 已完成均衡”。
数据要走快照还是纯日志，取决于执行时可用历史；没有可靠字节/速度数据时，预览不能编出“搬 10 GB、耗时 30 秒”。

## 预览后状态变了，怎么处理

| 场景 | 点击执行之前 | 已经开始之后 |
| --- | --- | --- |
| 日志增长、进度前进、心跳更新 | 重新检查，目标不变即可继续 | 正常追赶，不把新写入当作计划失效 |
| Leader 变化，成员没有变 | 重新确认；必要动作仍在已展示的切主范围内才继续 | 重新检查下一步；已发出的切主不换目标重试 |
| node-6 暂时离线 | 明确“暂不能执行”；不替换成 node-7 | 在预算内等待，超限报告部分完成/待恢复；不替换 node-6 |
| 其他人修改 G1 成员、相关策略/约束/库存/标签 | 计划失效，展示变化，重新预览 | 停止新步骤，先处理已接受动作，再基于实际状态重做剩余计划 |
| 其他 Group 改变了用于预测分布的相关 Node 数量 | 预计效果基线变了，重新预览 | 停止新增推进，保留已完成结果；不谎报原均衡效果仍成立 |
| 本计划添加 Learner 或完成成员替换 | 尚不适用 | 有操作关联证据就继续，不把自己的正常变化判成失效 |
| 计划首次执行有效期已过 | 不执行，重新预览 | 已受理任务使用自己的执行总期限，不被候选 TTL 中途取消 |
| 超时/Control 重启/响应丢失 | 若已经受理，找回原 operation，不新发一份 | 查原步骤的结果/失效证明，不盲目重发，不自动重新选举恢复控制 |

固定的是**目标和动作边界**，不是每个步骤的执行时刻。安全下一步可以随状态变化调整，例如旧 Leader 已自然离开待移除节点，就跳过不再必要的 transfer。新增目标、扩大范围或增加未获许可的切主，必须重新审阅计划。
预览不预留资源；运行中出现变化也不把已完成的迁移自动回滚。已开始的 Joint 交给 Raft 安全完成，之后再处理后续步骤。部分完成、未知结果和待清理都要单独显示，不能合成一个绿色“成功”。

## 本轮建议与后续细化

| ID | 建议规则 | 状态 |
| --- | --- | --- |
| S2-PREVIEW | 显示明确范围、角色/位置变化、数量均衡效果、服务影响、临时资源和未知依据 | APPROVED |
| S2-BIND | 执行同一不可变 planId/revision/digest；单 Control 持久 PlanStore，不依赖目录/etcd；重复提交不再次执行 | APPROVED |
| S2-DRIFT | 普通运行变化重检；暂时不可用有界处理；外部硬前提/效果基线改变要求重新预览；自身进展有证据才继续 | APPROVED |
| S2-IMPACT | 每 Group 预览明确允许 0 或最多 1 次必要普通切主；整批默认逐 Group，失败/未知停批；不自动调用人工恢复 | APPROVED |

以上行为已确认；详细契约由 [19 API](19-Rebalance-Plan-API.md)、[20 持久化](20-Rebalance-Plan-Persistence.md)及其服务端/wire owner 补齐，当前待审入口是 S2.2。不会把产品规则认可当成线格式批准或施工授权。
架构方向：复用 Placement/Executor/Client Admin；Control 的不可变计划、独立执行意图、预检策略分别拥有状态与不变量；Membership/复制/选举仍属 Raft。无新模块、线程或通用流程引擎；全部验收 NOT_RUN。
