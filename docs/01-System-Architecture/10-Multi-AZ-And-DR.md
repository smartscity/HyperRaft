# 多 AZ、多 Region 与独立集群容灾

## 现行范围 · 2026-12-14

单 Cluster、同 Region、三机房的 Group 放置与受控迁移已接入 Control。
三个 Voter 每个机房各一票，两个 Learner 不投票。任一机房退出后，另外两票在健康、互通且满足 Raft 日志和选举条件时可选主、提交。
迁移先追赶，再在同一机房内替换投票副本，Joint 的新旧两侧都保留此分布。
物理独立性和持久化能力由部署方核实。整 Region 故障、跨集群业务主备和自动流量切换仍为待审设计。
见[配置与操作步骤](../03-Configuration/13-Topology-And-Protection.md)和[换票规则](../05-Code-Level-Design/12-Control-Plane/03-Rebalance.md)。

## R3 历史提案 · 2026-10-18

以下记录原设计评审和未实施的其他部署方案。三机房的现行范围以上节为准。
[审阅入口](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md)记录用户决定；本页拥有部署策略、故障承诺与架构取舍，不定义现行 Java/YAML/线协议。

## 本轮结论与待审范围

用户要求保护范围按需配置、可以逐 Group 切换，多 AZ 能力以后实现，先确认其他能力。
建议以 **Group 为策略粒度**，推荐同 Region 多 AZ 同步保护；跨 Region 同步为接受更高延迟的可选方案，远端异步仅承担另列的备份用途。
“同区域 RPO=0，跨 AZ 不建议”的反馈存在术语交叉：本设计的 Region 包含 AZ；要保护同 Region 的机房故障，就必须跨 AZ 保存数据。
因此推荐的是“日常同步尽量留在同 Region，跨 Region 同步按需启用”，不是省略跨 AZ 确认。此推荐及具体拓扑仍待审，不伪称用户已批准降低灾难保护。

原“任何时候 RPO=0”落实为：对 Group 已选择的故障范围始终保持零丢失，保护不足时不隐式降级。单 AZ 和单 Region 是不同选择；远端异步不能同时承诺整个源 Region 毁损时零丢失。
数据安全、提交可用性、恢复时长分别展示；配置选择不能伪造部署能力。

## TiDB 2-2-1 的准确含义

TiDB 官方方案是 **一个逻辑集群，三个物理地域，五个数据投票副本，按 2+2+1 分布**；示例位于五个 AZ。
多数派为 3，任何一个地域最多 2 票，所以提交必须跨地域。任一地域失效后仍有多数派；这不是“两地三中心、只有近端同步、远端异步”。
第三地域运行数据副本，不能替换成不存业务日志的普通目录节点。一次提交可以由地域 A 的两票加 C 的一票完成，不保证固定的 B 已有全部数据；A 失效后 B+C 必须按同一 Raft 历史恢复，不能强制 B 两票独立服务。
依据：[TiDB 容灾总览](https://docs.pingcap.com/tidb/stable/dr-solution-introduction/)、[跨地域部署示例](https://docs.pingcap.com/tidb/stable/dr-multi-replica/)。这里只借鉴机制，不照搬其 RTO 或吞吐数字。

## 逻辑 Cluster 与物理拓扑分离

术语由[领域模型](../02-Domain-Model/06-Topology-And-Protection.md)拥有。Cluster 不等于 Region 或 AZ；Node 关联 Region/AZ/Host，Group 的实例在一个 Cluster 中选取成员。
同一个实例跨 AZ 仍共享 Membership、term、日志历史和选举；AZ 中没有额外的“本地 Group Leader”。
独立 A/B Cluster 则保留两套本地 Raft，通过业务复制形成 ACTIVE/STANDBY。此前认可的独立主备方向保留，与单 Cluster 跨 AZ 是可组合的两层能力，不能混用切换协议。

![同步保护范围与可选远端备份](assets/multi-az-protection.svg)

### Deployment example: Hong Kong and Singapore

This illustration expands the independent-cluster model: Hong Kong has AZs
`hk-a` and `hk-b`, and Singapore has AZ `sg-a`. Each site shows three separate
Hosts, each running a Node with one voting replica of its local G1 instance.
The AZ names are illustrative labels, not cloud-provider identifiers.

![G1 local replicas and independent-cluster replication in Hong Kong and Singapore](assets/group-dr-topology.svg)

[Open the interactive HTML](assets/group-dr-topology.html) to highlight local
Raft replication or cross-cluster business replication.
[Source and embedding instructions](assets/README.md) explain how to keep the
interactive version alongside this static Markdown preview. If a repository
viewer shows HTML source, download the HTML and open it in a browser.

`G1@A`, `G1@B`, and `G1@C` represent three independent local Raft histories for
the same business Group. B and C each have a local Leader while their G1
instances are STANDBY; only G1 in A is ACTIVE. The business role is per Group,
not a cluster-wide role. One Cluster per DC is an example, not a placement rule.
The diagram shows 3 Voters per instance and omits Learners; it does not revise
the current 3V+2L placement policy.

The arrows describe replication relationships, not success acknowledgments.
A local 2/3 quorum alone does not establish cross-site RPO=0. Synchronous
protection, remote asynchronous backup, arbitration, and fencing retain the
contracts below and in the owning design documents. This is an **IN_REVIEW
design illustration**, not implemented DR, an approved deployment, or an
Architecture Freeze.

## 可配置部署方案（候选方案，不是已存在配置枚举）

| 方案 | 拓扑和确认 | 承诺与限制 |
| --- | --- | --- |
| 同 Region 三 AZ，推荐基本形态 | 单 Cluster、每 Group 3 Voter 分散 1+1+1；可以另有 2 Learner | 2/3 提交自然跨 AZ；任一单 AZ 故障后有完整历史和多数派。保护范围不包含整个 Region 毁损 |
| 同 Region 仅两 AZ，保持一个 Raft 实例 | 例如 4 个数据 Voter 按 2+2 放置，提交需 3 票 | 成功提交跨两个 AZ；失去任一 AZ 后剩 2 票不能继续提交。RPO=0 不等于自动恢复写入；未来方案，当前固定 3V+2L 不支持 |
| 同 Region 两个独立 Cluster 强同步主备 | A/B 各有本地多数派；成功前必须两边持久确认，B Leader 跟随 A Leader 业务流 | 可保护一个站点故障前的成功数据；接管另需独立仲裁和旧主隔离，灾后新写的异地保护不能凭空存在 |
| 跨三个 Region 的单 Cluster | 5 个数据 Voter 按 2+2+1，提交需 3 票 | 保护任一单 Region 故障；正常写入承担跨 Region 确认延迟。未来需调整当前固定副本数策略 |
| 跨 Region 的独立 Cluster 强同步 | A/B 本地 Raft 加跨群持久确认 | 保留独立主备模型；跨 Region RTT 进入成功路径，目标/链路不可用时不能异步降级成功 |
| 上述近端同步保护 + 远端异步备份 | 近端按自己的同步策略提交；远端不参与其成功条件 | 近端故障范围内 RPO=0；整个近端 Region 毁损且只剩异步备份时 RPO 非零或未知，不授权自动有损提升 |

两个 AZ 中仅按 2+1 放置普通 3 Voter：两票可能都在同一个 AZ，不能保证任一 AZ 毁损后的数据零丢失或可用性。
若另加“提交必须两 AZ 都有持久确认”，已经改变提交契约，必须专门审阅；失去多数派后的选举问题仍没有解决。
第三个 **数据 Voter** 可以组成标准 Raft 多数派；只保存目录元数据的 witness 不可直接算作业务 Raft 数据票。
当前 3V+2L 是三票，不是五票；Learner 是否追平不能替代 Voter quorum。

## 安全条件及中间状态

标准稳定 Raft 配置有 N 个数据 Voter，多数派 q=floor(N/2)+1。对承诺覆盖的每个故障集合 F：

- 数据不能只落在 F 中：任何允许的提交集合都必须在 F 外有可恢复的持久数据；标准多数派模型下，F 内票数 < q 是这一放置条件。
- 要承诺 F 发生后可继续选举/提交，还需 F 外健康且互通的票数 ≥ q。不能把仅有存活数据当作已有多数派。
- 仍需 Raft 的当前任期、日志新旧、持久化和恢复规则；上述计数不是独立的共识算法证明。

创建、Rebalance、Drain、手工成员变更和策略变更都检查同一保护约束；不能只检查最终目标。
每个中间 Stable 配置、Joint 两侧各自多数派及其故障存活能力均须满足所承诺的条件。不能为了移除一个 AZ 先破坏保护，再称最终会补齐。
新副本先准备并按快照/日志追赶，达到成员 owner 的晋升条件后再变为 Voter；快照/重传不改变多数派。
拓扑未知、物理 Host 复用、标签与 inventory 冲突或能力不足时，拒绝创建/新治理方案或报告保护未知；不能静默按单机房假设通过。
拓扑配置更新不能把已运行成员立即迁到“新的故障域”；策略和拓扑版本须进入预览摘要，执行复核，变化需重新审阅。

## 写入、读取、外部事件与可用性

标准跨 AZ/Region 单实例依赖自身 Raft 的持久提交和线性读，配置只限制部署，不在 Control/HTTP 回包处另造共识。
声明持久 RPO=0 必须核验所需副本的磁盘同步语义。仅写内存或页缓存的 ACK 不能参与该保护证明。日志、快照、控制证据及恢复标记均需满足选定持久化契约。
独立 Cluster 强同步必须有跨群受保护的提交/可见边界：本地提交不足以提前回复成功、暴露权威读取结果或发 Kafka 事件。
B 的持久确认和应用完成分别计量；接管前应用到恢复边界，不能让尚未复制的尾部成为外部事实。协议细节由[主备设计](../05-Code-Level-Design/12-Control-Plane/10-Cross-Cluster-Migration.md)拥有，尚需详细审阅。

同步成本包括网络往返、远端持久化与排队；流水/批量可以提高吞吐，不能消除距离带来的延迟。没有测量依据不承诺固定 TPS 或毫秒数。
保护条件不足时有界背压/失败；不自动从同步切异步。新增备份的首次快照期间，只有既有保护仍有效才可继续确认受保护写入。
故障后旧成功数据已保住，与灾后新写还能否再承受另一个故障域毁损分开判断；若要求始终还有异地副本，必须恢复该副本或具备另一数据故障域，否则暂停相应新写。
Kafka/Sink 仍未实现。未来业务状态与待发事件需共享受保护历史，再处理发布者隔离和重复消费；数据库 RPO=0 不自动等于 Kafka 自身也具备机房容灾。

## 目录与服务权限

单实例跨 AZ 的 Leader 故障由业务 Raft 处理，无须每次向系统目录申请新 ACTIVE，更不能让 Control 指定谁当选。
系统目录用于动态创建、排他意图和独立实例间授权，复用内置 Raft，不引入外部 etcd。
目录也需按承诺的故障范围部署：机房级可跨三个 AZ，地域级可跨三个 Region；A/B/C 各一票只在三者确实独立且存活两票时可仲裁。
目录节点可以与业务节点共机部署独立角色，不要求第三套完整业务 Cluster，但共机故障与资源争用必须计入。
目录多数派不存业务数据时不能替业务复制补洞。独立主备的授权/隔离仍见[目录契约](../05-Code-Level-Design/12-Control-Plane/08-Group-Catalog.md)；不能用 epoch 更新推断旧主已停。
Control 多实例 HA 继续后置；目录存活不代表 Control 自动接管。跨站操作需要可在存活侧运行的控制入口。

## 逐 Group 切换与恢复

支持逐 Group 预览与发起，不默认整 Cluster 一起切。建议首版批次并发为 1；第一个未明确完成就不启动下一个，无自动跳过失败 Group 或更换目标。
每个计划绑定 Group、实例、目标、有效 Membership、topology/policy 版本、保护前后效果及预算。跨 Group 不承诺原子切换或跨组事务一致性。
同实例内切主请求目标参与合法选举；跨独立实例按 freeze → 最终 H → B 持久且应用到 H → 授权 → 激活 → 路由交接。
人工切主只尝试一次，结果未知就查询，不重复提名。批次部分完成保留每 Group 的真实状态，恢复不能把已写入新数据的 Group 直接回退到旧主。
<1 秒只保留为预检满足时的计划切换目标。跨 Region 可以选择更宽时限；不能为了达到时间指标减少同步确认或跳过隔离。
授权交接前可在确认没有目标授权后安全恢复源；交接后切回是新操作。多 AZ 故障自动选举与人工一次切主不是同一重试策略。

## 延后实现与审阅门禁

本轮不改现行 ClusterId 校验、不加 Region/AZ 配置字段、不改固定 3V+2L、不改 quorum、持久化、线格式或公共 API。
多 AZ 完整能力需拓扑硬约束、成员变更各阶段验证、能力协商和真实故障域验收；现有可选 failure-domain 排序不是该能力已实现的证据。
推荐拓扑、两 AZ 的可用性取舍、跨 Region 保护选择和提交协议仍待用户审阅；部署方必须验证实际独立故障域，不由文档虚构。
下一批可先审现有单 Cluster 控制能力，见[能力审阅顺序](../05-Code-Level-Design/12-Control-Plane/14-Capability-Review-Queue.md)。不能将多 AZ 后置理解成已批准其余全部设计或启动实现。
