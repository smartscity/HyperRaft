# Raft 角色、追赶与容灾：参考实现调研

调研日期：2026-10-18。**只读资料/源码核对，不是性能验证**。master 链接会变化；实现前需固定所采用的版本。
本页只拥有外部参考与选择理由，HyperRaft 契约分别由领域、Rebalance、目录和主备协议文档拥有。

## R3：地域与 AZ 的补充核对

TiDB [容灾总览](https://docs.pingcap.com/tidb/stable/dr-solution-introduction/)和[部署示例](https://docs.pingcap.com/tidb/stable/dr-multi-replica/)中的 2+2+1 是同一逻辑集群跨三个地理地域、五个数据投票副本，保护单地域故障；不是两地三中心的异步远端。
文档中的 TiKV Region（数据分片）与地理 region 不可互换。第三地域的数据 Voter 不能用不保存业务日志的目录 witness 替换。
TiDB [DR Auto-Sync](https://docs.pingcap.com/tidb/stable/two-data-centers-in-one-city-deployment/)可以在故障后转异步；其非同步状态不保证灾难 RPO=0，不能照搬为始终严格保护。
OceanBase [主备保护模式](https://www.oceanbase.com/docs/common-ocp-1000000006644219)区分等待强同步备库、失联停写的最大保护，与允许故障降级的最大可用；[V4.4.2 BP1 支持说明](https://www.oceanbase.com/docs/common-oceanbase-database-cn-1000000005932839)有版本限制。
本项目的取舍与未来拓扑由[多 AZ 架构](../../01-System-Architecture/10-Multi-AZ-And-DR.md)拥有。外部文档不是本项目的性能或协议验证证据。

## 角色建模

| 系统 | 已核对事实 | 对 HyperRaft 的启示（设计推断） |
| --- | --- | --- |
| SOFAJRaft | NodeImpl 同时使用成员配置和 FOLLOWER/CANDIDATE/LEADER 等运行状态。stepDown 将内部状态设为 FOLLOWER，但 isLearner() 为真时不启动选举计时器；复制器区分 Peer 与 Learner | 成员资格和运行状态分离有先例；对用户展示应收敛，不能让 UI 使用者自己猜合法组合 |
| Aeron Cluster | Cluster.Role 为 FOLLOWER/CANDIDATE/LEADER。恢复与日志追赶还有独立阶段；不能把角色枚举当作全部生命周期 | 简明角色与详细同步阶段可以并存；其 Standby 不等同于普通 Follower 或 HyperRaft Learner |

依据：[JRaft NodeImpl](https://raw.githubusercontent.com/sofastack/sofa-jraft/master/jraft-core/src/main/java/com/alipay/sofa/jraft/core/NodeImpl.java)、[Aeron Cluster.Role](https://raw.githubusercontent.com/aeron-io/aeron/master/aeron-cluster/src/main/java/io/aeron/cluster/service/Cluster.java)、[Aeron 恢复说明](https://github.com/aeron-io/aeron/wiki/Cluster-Tutorial)。

本项目选择见[统一角色视图](../../02-Domain-Model/05-Replica-Roles-And-DR.md)：保留内部唯一事实，对外 LEARNER/FOLLOWER/CANDIDATE/LEADER；不同维度不合并成一个可变大枚举。

## Cluster、业务与跨 AZ

| 系统 | 组织方式 | 独立集群主备能力与边界 |
| --- | --- | --- |
| JRaft | 提供 Multi-Raft-Group 库，GroupId 区分共识组；不是“一个 Cluster 只允许一个业务” | 应用可把 peers 部署在不同 AZ/机房，需承担 quorum 网络延迟；组内投票不自动解决独立集群业务写主交接 |
| RheaKV | Store 可有多个 Region；PD 可管理多个以 clusterId 隔离的集群 | clusterId 是管理隔离，不能据此推断内置跨集群 DR；公开指南描述的 PD 功能是 Leader 均衡/分裂等 |
| TiKV/PD | Region 对应 Raft Group；通过拓扑标签放置副本、调度 Leader | 跨地域单 Group 与多个独立 TiDB 集群不同；后者可用 TiCDC 增量复制，需遵守其一致性边界 |
| Aeron Cluster | 一个 Cluster 的多个服务消费同一条有序复制日志 | Premium Cluster Standby 接收日志并运行服务，不参与源端共识，可提升为新集群；异步复制存在灾难丢失风险 |

依据：[JRaft 项目说明](https://github.com/sofastack/sofa-jraft)、[JRaft 部署与多机房说明](https://www.sofastack.tech/projects/sofa-jraft/jraft-user-guide/)、[RheaKV 指南](https://www.sofastack.tech/projects/sofa-jraft/jraft-rheakv-user-guide/)、[TiKV Multi-Raft](https://tikv.org/blog/building-distributed-storage-system-on-raft/)、[TiDB 放置规则](https://docs.pingcap.com/tidb/stable/placement-rules-in-sql/)、[TiCDC](https://docs.pingcap.com/tidb/stable/ticdc-overview/)、[Aeron 架构](https://aeron.io/docs/aeron-cluster/overview/)、[Aeron Standby](https://aeron.io/premium-docs/aeron-cluster-standby/standby-overview.html)。

Aeron Standby 的备用节点在提升前不必已组成独立投票集群。本项目提议 B **提前运行自己的 Raft** 来持久保护接收数据，因此是借鉴主备思想，不是照搬 Aeron 的实现。
JRaft 没有“单业务/禁止跨 AZ”的上述限制；业务 StateMachine 如何组织由应用决定。RheaKV 的多个 clusterId 也不是互为主备的自动声明。

## 外部依赖与 catch-up

JRaft 的标准初始 peer 配置和本地持久存储不要求外部 etcd；RheaKV 的 PD 可选，元数据存储使用内嵌 RheaKV。
Aeron 官方[三节点部署](https://aeron.io/docs/cluster-quickstart/cluster-quickstart-overview/)不要求 etcd。
TiKV PD 在[源码](https://github.com/tikv/pd/blob/master/server/server.go)中启动内嵌 etcd，不能泛化成所有 Raft 都必须依赖外部 etcd。
本项目的“不引入外部 etcd”是已确认约束；复用自身 Raft 的目录是待审选择，不是这些产品替我们证明过的方案。

Raft 的快照表示一个已知位置的状态基线，后续日志用于恢复增量。先建立受权的接收副本与非投票约束，再判断日志是否足够；需要快照时，数据恢复顺序才是“快照 → 后续日志”。
参考 [Raft 论文的成员变更与日志压缩章节](https://raft.github.io/raft.pdf)及 Aeron 恢复说明。具体本地步骤见[追赶流程](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)，独立集群的基线和增量另见[主备协议](10-Cross-Cluster-Migration.md)。
