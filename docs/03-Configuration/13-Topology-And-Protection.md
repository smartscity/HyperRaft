# 未来拓扑与保护策略配置

Revision R3 — **IN_REVIEW，未实现**。这里定义未来外部输入的语义；不是可以复制到当前 YAML/JSON 的配置，也不修改 ServerConfig。
术语由[领域模型](../02-Domain-Model/06-Topology-And-Protection.md)拥有；部署方案与故障范围由[多 AZ 架构](../01-System-Architecture/10-Multi-AZ-And-DR.md)拥有。

## 输入及归属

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

## 生效规则

1. 配置只表达意图；预览绑定 topology/policy digest 和实际 Membership 版本。
2. 校验节点、资源、兼容能力及整个转换路径，无法满足则拒绝，不降低副本数或故障域要求。
3. 实施阶段必须定义策略版本的持久安装和恢复规则；只改配置文件不能改变提交条件或生效成员。
4. 加强保护先准备/追赶并验证新副本，再激活；降低保护需新方案和明确确认，不以超时触发。
5. 不支持该能力的二进制拒绝启用新策略，不能忽略未知字段后按旧规则报告受保护。

当前保留原 Cluster/Node 标识、有效 Membership 恢复、固定 3V+2L Planner 及配置格式；不因这份未来文档增加新配置枚举或持久字段。
部署标签由受信 inventory 提供，不能从公网 IP、延迟测量或用户随意改名推断真实机房独立性。
