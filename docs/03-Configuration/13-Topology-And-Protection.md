# 单集群三机房配置

在 [Control 配置](10-Control-Plane.md) 的 `governance` 对象内增加 `multiCenter`，按 Group 启用。
以下示例沿用该页的六个节点和一个 Group。保持原有 `storeId`、初始化方式和节点地址。
需要 `completeGroupInventory=true`、Admin 版本下限至少为 7，且所有节点均已纳入同一 S2 治理权限。

```json
{
  "multiCenter": {
    "revision": "site-map-1",
    "locations": [
      {"nodeId":"node-1","region":"east","zone":"a","host":"host-1"},
      {"nodeId":"node-2","region":"east","zone":"b","host":"host-2"},
      {"nodeId":"node-3","region":"east","zone":"c","host":"host-3"},
      {"nodeId":"node-4","region":"east","zone":"a","host":"host-4"},
      {"nodeId":"node-5","region":"east","zone":"b","host":"host-5"},
      {"nodeId":"node-6","region":"east","zone":"c","host":"host-6"}
    ],
    "groups": [
      {"groupId":"group-1","region":"east","zones":["a","b","c"]}
    ]
  }
}
```

| 配置 | 约束 |
| --- | --- |
| `revision` | 非空版本标识。每次变更都使用新值。整个对象的内容也参与计划绑定。 |
| `locations` | 覆盖本 Cluster 全部节点，每个 Node 恰好一次。区名在 Region 内唯一。机房独立性由运维核实。 |
| `host` | 物理宿主机的全局唯一标识，区别于 RPC 地址。启用时要求清单中每个 Node 独占一台宿主机，含迁移备用节点。 |
| `groups` | 每组只登记一次，明确同一 Region 下三个不同机房。至少五个合格节点，三个机房各至少一台，才能形成目标。未登记组沿用原算法。 |

## 启用和迁移

1. 核实网络、磁盘同步能力和实际宿主机。已有 Group 要先核对有效成员。三个 Voter 须各占一个机房，Learner 也须在指定范围。新部署按[现有启动成员配置](../05-Code-Level-Design/02-Core/03-Membership.md)设置，例如节点 1、2、3 投票，4、5 跟随，6 备用。修改 Control 配置不会改写 Raft 日志或创建 Group。
2. 启动 Control，使用 [S2 预览命令](10-Control-Plane.md) 和新的幂等键。下方请求演示迁出节点 1。审阅前后成员、所需切主许可、临时副本峰值和 `blockers`。仅对 `EXECUTABLE` 计划按原 revision 与 digest 发起执行。
3. 执行后核对实际成员和追赶状态。一次换票只在同机房替换。停掉机房 a 后，健康且互通的 b、c 两票可按原 Raft 规则选主。机房故障时治理可能因清单采样不全而暂停，业务选举无需 Control 在线。

```json
{
  "groupIds": ["group-1"],
  "constraints": {"excludedNodes": ["node-1"]},
  "transferPolicy": {"maxTransfersPerGroup": "1"}
}
```

| 结果 | 处理方式 |
| --- | --- |
| `PLACEMENT_INSUFFICIENT_VOTER_ZONES` | 检查排除规则、节点状态及各机房剩余候选。禁止用 Learner 凑票。 |
| `PLACEMENT_UNSATISFIABLE_PLACEMENT` | 扩充允许范围内的可用节点，确认有足够空间放置五个副本。 |
| `CURRENT_THREE_ZONE_POLICY_VIOLATION:<group>` | 已有成员不合规，计划被阻止。先单独审查和修复原布局，禁止仅通过重命名机房消除告警。 |
| `REPLAN_REQUIRED` | 核实当前成员、库存和策略，先查清未完成操作，再用新键预览。旧 key 仍可能返回已保存的预览。 |

## 配置边界

策略在 Control 启动时装入，按部署配置维护。变更前应停止新治理、核对未决命令并审查新的机房与 Group 清单。
删除 Group 策略、移除 `multiCenter` 或显式配置为 `null` 会在重启后关闭相应约束，后续新计划按普通规则生成。
旧计划保留原策略指纹，不能在新策略下继续发起变更。现有方案没有独立持久化的策略下限、在线探测物理位置或跨集群主备切换。
故障后能否恢复写入取决于实际存活副本、日志、持久化和网络。详见[故障范围](../01-System-Architecture/10-Multi-AZ-And-DR.md)。

## R3 其他拓扑与保护策略提案

以下为待审设计，含跨 Region 策略和跨集群备份，不属于上述 JSON 的可用字段。

### 输入及归属

| 输入 | 作用与校验 |
| --- | --- |
| 拓扑 inventory revision | 固定本次规划看到的全部 Node 位置；跨页/执行不得混版本 |
| Node 的 Region/AZ/Host | 物理故障域；AZ 在 Region 下唯一，Host 身份防止进程伪装不同物理副本 |
| Group 的保护策略与版本 | 明确单 AZ 或单 Region 故障范围、同步机制、提交可用性要求 |
| 允许/排除位置及 Leader 偏好 | 硬放置约束与软偏好分开；偏好不能任命 Leader 或突破安全约束 |
| 可选独立 standby/远端备份关系 | 来源/目标实例及同步或异步用途；异步不算进源端零丢失确认集合 |
| 操作预算与批次并发 | 有限 deadline、资源上限；逐 Group 执行，建议切换批次并发 1 |
| 持久化能力 | 所需副本提供真实 durable ACK；拒绝将 `StorageConfig.sync=false` 的内存/页缓存确认当作零丢失保护 |

推荐项是同 Region 跨 AZ 同步保护；跨 Region 同步必须显式选择并展示延迟/可用性代价。
远端异步备份可以作为附加策略候选，必须展示“不覆盖源 Region 整体毁损的 RPO=0”。不提供隐含 auto-downgrade 或 allowDataLoss 默认值。

### 生效规则

1. 配置只表达意图；预览绑定 topology/policy digest 和实际 Membership 版本。
2. 校验节点、资源、兼容能力及整个转换路径，无法满足则拒绝，不降低副本数或故障域要求。
3. 实施阶段必须定义策略版本的持久安装和恢复规则；只改配置文件不能改变提交条件或生效成员。
4. 加强保护先准备/追赶并验证新副本，再激活；降低保护需新方案和明确确认，不以超时触发。
5. 不支持该能力的二进制拒绝启用新策略，不能忽略未知字段后按旧规则报告受保护。

当前保留原 Cluster/Node 标识、有效 Membership 恢复、固定 3V+2L Planner 和计划持久化格式。
部署标签由受信 inventory 提供，不能从公网 IP、延迟测量或用户随意改名推断真实机房独立性。
