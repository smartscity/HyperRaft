# 拓扑、故障域与 Group 保护范围

本页拥有拓扑术语和保护不变量。[架构](../01-System-Architecture/10-Multi-AZ-And-DR.md)拥有部署取舍，[配置](../03-Configuration/13-Topology-And-Protection.md)拥有外部输入语义。

现行实现只覆盖单 Cluster 三机房。Core 的 `TopologyLocation` 表达物理位置，`ThreeZonePolicy` 校验同 Region 三个不同机房、每区一票、成员位置合法。Control 的 `PlacementTopology` 持有不可变的完整节点清单、Group 策略和版本指纹。
保护检查约束放置和受控迁移。选举、投票和实际成员仍由原 Raft 对象决定。下文的完整保护等级生命周期和独立主备仍属提案。

## 两个正交维度

| 概念 | 唯一含义 | 不代表什么 |
| --- | --- | --- |
| Cluster | Node 的逻辑成员、管理和通信隔离边界 | 不是物理机房，也不是全局 Leader |
| Region | 地理地域及其共同故障范围 | 不是另一个逻辑 Cluster；不是 TiKV 的数据分片 Region |
| AZ | Region 内经部署确认的独立供电、网络等故障域 | 不因配置了不同字符串就获得物理独立性 |
| Host | 物理宿主故障域；多个进程可能共用 Host | 不等同于 NodeId |
| Node | 一个逻辑 Cluster 内的运行进程，关联一份拓扑位置 | 没有全局 Raft 角色 |
| Raft 实例 | 一个 Cluster 内某 Group 的共识历史，成员可以位于多个 AZ/Region | 不因跨 AZ 就拆成多个独立 Leader |
| 业务 Group | 用户操作和保护策略的粒度；可以选择独立实例间主备 | 不自动获得跨 Group 事务或原子切换 |

逻辑关系为 Cluster → Nodes、Raft 实例 → configured Nodes；物理关系为 Region → AZ → Host。
二者通过 Node 的位置关联，不把 Region 塞到 Cluster 之上作为新的逻辑管理层。一个 Cluster 可以跨物理 Region；一个 Region 可以承载多个 Cluster。
每个 Raft 实例仍只有一个当选 Leader；跨独立 Cluster 的业务主备才有各自本地 Leader 和 ACTIVE/STANDBY。

## R3 完整保护契约提案

每个 Group 的 `ProtectionPolicy`（提议领域名）明确：允许部署的故障域、受保护的故障集合、数据复制机制、成功所需的持久确认、故障后的可用性目标及版本。
`RPO=0` 必须附带范围，例如“任一单 AZ 永久故障”或“任一单 Region 永久故障”。不承诺所有持久副本同时毁损后仍恢复数据。
“远端是异步备份”是独立事实，不能把该备份的 lag 隐藏在一个不带范围的绿色 RPO=0 标签里。

保护范围内，已确认成功及已外部可见的业务必须存在于故障后可恢复的持久历史中。日志收到、日志持久、已提交、已应用分别观察；只有内存接收不能充当持久确认。
数据保存完整不等于剩余成员有选举多数派；数据零丢失、能否继续提交、多久恢复是三个不同结论。

策略生命周期：候选 → 已审阅计划 → 安装/追赶 → 验证保护条件 → 生效。单纯修改配置或标签不改变有效 Membership/提交规则。
提升保护等级前先形成新保护；降低等级须显式审阅新保护范围，不能由超时、网络抖动或 Rebalance 自动降级。
保护条件不足时停止确认不受保护的新写，及时返回失败/结果未知，保持队列有界；不无限等、不自动改为异步成功。

## 状态归属（提议，不是现有 API）

| 对象 | 所有权与不变量 |
| --- | --- |
| TopologyLocation / TopologySnapshot | 不可变 Region/AZ/Host 映射、来源与版本；不含 Membership/Leader |
| ProtectionPolicy | Group 的保护范围、机制和约束；不由监控采样隐式修改 |
| ProtectionAssessment | 依据确定的 topology、policy、membership 版本产生的数据安全/可用性判断；未知不能当通过 |
| PreparedRebalancePlan | 固定目标及相关版本；拥有每个中间配置的保护预检结果 |
| 本地 Membership/复制 owner | 实际资格、持久日志、选举与提交；Control 不能用计算结果覆盖它们 |
| BusinessServingAuthority | 独立实例间的业务写权限；不接管单实例 Raft 选举 |

采用 Value Object、Policy/Specification 和既有 State/Command；不新建一个全能 RegionManager，也不把 region/az/保护布尔量散入 Runtime。
不新增模块、线程池或 per-Group worker；未来模块分工见[Control 模块架构](../04-Module-Architecture/12-Control-Plane.md)。
