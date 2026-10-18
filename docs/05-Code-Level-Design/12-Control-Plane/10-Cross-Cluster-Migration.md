# 跨 Cluster 主备复制、计划切换与灾难恢复

Revision R3 — **IN_REVIEW，未实现，实施后置**。替代 R1“停写后搬最终快照、永久退役 A、再启动 B”，撤回 R2 将异步暖备设为默认容灾保护的决定。
[领域模型](../../02-Domain-Model/05-Replica-Roles-And-DR.md)拥有身份与角色；[目录](08-Group-Catalog.md)拥有权威授权；[执行预算](12-Operation-Budgets.md)拥有上限；[验收](13-Lifecycle-Acceptance.md)拥有测试清单。

保护范围按 Group 配置，见[多 AZ 架构](../../01-System-Architecture/10-Multi-AZ-And-DR.md)。本页用于两个独立共识实例；单 Cluster 跨 AZ 的同一 Raft Group 不走本页的跨群授权。
R2 的基线、cursor、去重和计划交接框架保留为提案；强同步的全局提交/可见边界、证据编码和崩溃恢复尚未完成详细协议审阅，不能直接据此实现。

![独立本地共识与主备业务复制](assets/cross-cluster-dr.svg)

## 目标与明确的承诺

A/B 各有独立 Raft 实例和本地 Leader。正常状态 A=ACTIVE，B=STANDBY；B Leader 接收 A 的已提交业务流，提交到 B 自己的多数派并应用。
B 不是 A 的 Raft Follower，不投 A 的票，不共享 A 的任期、成员配置或多数派。
B 提前运行并持续追赶，不在停写窗口内才建组、传全量快照或安装应用。

| 场景 | 数据契约 | 可用性契约 |
| --- | --- | --- |
| 计划 A→B 切换（含手动发布前的流量交接） | 必须保留 A 冻结边界以前全部已提交业务效果，包括成功回复写入及结果未知但已提交写入 | 正常预检条件下以停写 < 1 秒为待验证目标；不满足预检延后；交接中故障可超时，不牺牲安全 |
| A 本地 Leader 故障 | A 本地 Raft 正常选举，B 继续按来源身份追赶 | 无须因此跨 Cluster 提升 |
| 已选保护范围内的 A 故障 | 成功/外部可见前，A 与 B 的本地多数派均已持久保存；B 按受保护历史恢复 | 另需旧主隔离和存活目录；不保证灾难 < 1 秒恢复 |
| B/链路无法完成必须的持久确认 | 不允许 A 提前成功或隐式异步降级 | 有界背压/失败，结果未知保留查询恢复，不无限排队 |
| 可选远端异步备份，源 Region 整体毁损 | 只保证其已收到的连续持久前缀；不保证源端所有成功数据 | 不属于 Region-loss RPO=0 保护，未授权有损强制提升 |

R3 选择方向为：保护范围内要求同步持久确认；异步流仅作明确范围外的附加备份候选，不能用旧 lag=0 采样证明灾难完整性。
不能仅推迟 HTTP 成功响应：A 的权威读、业务可见状态、Kafka 等外部事件也必须遵守同一受保护边界。仅本地提交但未远端确认的记录，不得提前成为这些外部事实。
B 的接收、持久、应用进度分别记录；持久确认保护数据，接管前完成应用保护服务语义。强同步需给出可恢复的提交决定和未知结果处理，不能把本页的 ImportBatch ACK 直接等同于完整跨群提交协议。
首次建备及灾后仅余单站期间，不能在缺少所选故障域保护时继续按原承诺确认新写。逐 Group 切换缩小操作范围，不免除该 Group 的同步保护。
所有业务 Group 可配置 DR，无人为 Legacy 类型；尚未实现/能力不足的代码部署必须拒绝开启 DR，不是兼容承诺。

## 复制的数据与唯一应用顺序

建议 `ReplicationCursor(lineageId, ownerEpoch, sequence)` 表示有序业务流；另外保存来源 RaftInstanceId/logIndex/term 供定位，不能跨实例比较 logIndex。
sequence 在同一 lineage 内单调连续，跨正常交接延续。它由源端框架日志封装记录，恢复自日志/快照，不由 Control 或内存计数器单独发号。
未提交条目不导出；leader 变更后的未提交尾部只按正常 Raft 规则修复，不让 B 接触未提交分支。

`CommittedBusinessBatch` 是 R2 的提议名，指来源本地 Raft 已提交；不等同于已满足跨群受保护提交，最终命名/边界仍待审。它绑定来源、目标实例、ownerEpoch、前一 cursor、连续 sequence 范围、格式版本及内容摘要。
它携带已提交业务 Command 的确定性输入，不携带 A 的选票、Membership 或可直接覆盖 B 的 Raft 元数据。
B 的 `ImportBatch` 是框架条目：先经 B 本地 Raft 提交，再由 State owner 校验连续性/去重并调用原业务 apply。
不向 Command 或 StateMachine.apply 增加网络 Context/Closure/Sink；来源信息和 cursor 由框架封装拥有。

1. A 仅向已登记 STANDBY 实例输出已提交前缀；Leader 换人后重新验证实例、epoch 和 cursor 再续传。
2. B 仅由本地 Leader 接收；B leader 换人，发送端读取新的持久 cursor 后继续，不能相信旧 Leader 的未完成 ACK。
3. 同 cursor/同摘要重复批次幂等；同 cursor/不同内容拒绝并停止该复制流；有缺口不跳过，不以收到最大 sequence 当作连续进度。
4. 分别记录 received、durable（B 多数派已持久并提交）、applied（业务已应用）进度。只有 durable 可作持久复制 ACK，计划切换还要求 applied 到最终 H。
5. cursor 去重状态与业务状态处于同一有序 State owner；二者共同进入一致性快照。恢复从快照 cursor 重放后续 B 日志，防止 crash 后业务已恢复却遗失去重边界。
6. 源流清理只能依据目标连续 durable cursor 和可重建的基线；收到网络 ACK 不足以删除唯一恢复材料。

业务必须具有确定性 apply，时间、随机值、外部输入已包含在命令中。备端重放不能重复外部副作用。
未受支持的外部副作用/定时自行写入/Sink 实现不允许开启该 DR 模式；先解决其确定性与 fencing 契约。
客户端 requestId 仍只做关联，流内去重不自动提供业务客户端 exactly-once。

## B 首次建备：先准备接收者，数据按基线再增量

1. 目录登记 B 的独立实例、初始本地成员、应用/codec/snapshot 能力与 STANDBY intent；业务写门从创建起关闭。
2. A 在可恢复的一致位置 S 捕获不可变业务基线，包含应用状态、幂等业务状态（若应用具备）和流 cursor；同时 pin S 之后增量。A 只有既有同步保护仍有效才可继续确认受保护的新写；首次唯一备份未就绪时不能伪称 RPO=0。
3. 受权 B 节点流式接收、校验、force 基线；它不是 A 的投票成员。准备阶段只开放受限传输入口。
4. B 的初次 StandbyGenesis 引用该业务基线，使用 **B 自己**的初始 Membership；所有初始节点准备完再正常选举。不得将 A 的 Snapshot 元数据直接充作 B 的 InstallSnapshot。
5. B 只有这次新实例 genesis 可以从本地 index/term 0/0 开始；随后通过 ImportBatch 追赶 S+1 以后已提交业务流。以后切换不重置 B 日志。
6. 每个 B 副本本地准备/恢复包含相同基线摘要；B 内部新增 Learner 以后使用 B 自己的 Raft 快照/日志追赶。

若全部业务历史可用且初始状态可精确重建，可以从空基线完整重放；否则必须快照。
已有健康 B 从其 cursor 续传即可，不重新快照。保留窗口失效需要重新种备时，标记 RESEED_REQUIRED，生成新方案并隔离旧 standby 实例；不能在线覆盖已有实例的日志/业务状态。
快照和增量均不能无限 pin：达到存储上限停建备/退回待修复；A 是否可继续确认写入依既有保护条件，不因追赶任务把磁盘占满，也不绕过同步保护。

直观例子：快照保存“处理完第 100 万条后的状态”；安装后从 100 万零 1 条顺序重放。已有 B 若只落后 100 条且日志仍在，直接补日志，不重新快照。准备接收环境先于传数据，不代表空副本提前投票。

## 不可变计划与操作排他

`SwitchoverPlan` 绑定源/目标实例、当前 ownerEpoch、稳定 Membership 版本、应用格式、lineage、复制模式、资源/时延预算、前置条件、有效期和摘要。
计划预览展示源/目标本地 Leader、quorum 健康、连续 durable/applied lag、估计尾部大小、路由准备度和阻塞原因。
最终 H 是冻结后才产生的运行证据，不在预览时伪造。预览绑定的是取得 H 的协议和预算，不固定一个不断过期的旧 commitIndex。

执行使用与[Rebalance](03-Rebalance.md)相同的“planId + digest + expected revision + Idempotency-Key”原则；校验失败 PLAN_STALE，不重规划后直接执行。
同 Group 的 Rebalance、成员变更、Drain 与切换互斥。实际拓扑变化须重审；Leader 自然变化可在原计划允许的实例内重新观察，但会使快速切换预检重新开始。
复制流可在无切换操作时长期运行；某次切换超时不应关闭已有健康暖备。

## 计划切换状态机与安全点

| 阶段 | 动作与必须取得的证据 | 业务写权限 |
| --- | --- | --- |
| PRECHECK | B 暖备就绪，A/B/目录 quorum 健康；准备交接后的反向复制接收端/替代同步保护，应用版本和路由预热完成；占用排他意图 | A 可写 |
| FREEZING | A 协议 owner 停接新业务提案，处理已有队列，并追加 FreezeWrites(epoch, operation) | A 正在收口，B 禁写 |
| FROZEN | A 多数派提交并应用 freeze，得到最终连续业务 cursor H 和源证明 | 两边均禁写 |
| CAUGHT_UP | B durable、applied 都达到 H；内容链/基线与源证明匹配 | 两边均禁写 |
| GRANTED | 目录 CAS 将唯一 authorizedWriter 改为 B、新 epoch，持久引用源/目标证据 | A 禁写，B 尚需本地激活 |
| ACTIVATING | B 本地提交并应用 Activate(newEpoch, H, grantDigest)，验证当前任期及新方向同步保护；不能等开放写入后才补保护 | B 的授权和保护条件都就绪后可写 |
| ROUTED | 目录发布 B ACTIVE route，Client 刷新；核对实际可用性 | B 可写 |
| COMPLETED | A 为 STANDBY，确认 B→A 或已批准替代目标的同步保护持续有效，展示状态并释放临时 pin | B 可写，A 禁写 |

源 freeze 覆盖直接嵌入式写、客户端、转发及产生业务命令的内部入口。尚未 append 的工作明确“未接受”；已 append 的工作由 Raft 确定结果，不能当作回滚。
freeze 日志位置 F 之前的全部已提交业务形成 H；F 之后不得出现该旧 epoch 的业务条目。成员/本地治理与复制保留，不永久退役 A。
新任 A Leader 在 replay freeze、确认当前任期提交前不能开放业务，少数派旧 Leader 没有 quorum 不能产生新的已提交业务效果。

目标 Activate 只接受绑定本实例/本操作的新写主授权，且本地仍是对应 lineage/cursor 的 STANDBY；重复相同授权幂等，旧授权和不匹配摘要拒绝。
同一 epoch 的本地 gate 只允许由未授权/备用进入 ACTIVE，再进入 FROZEN/已撤销，不能反向重开。已经 freeze 的 epoch 收到迟到的相同 Activate 只能返回旧操作结果，不能重新开放门；Resume 必须使用目录授予的更高 epoch。状态与高水位随本地日志/快照持久恢复。
ACTIVE 对外写成功须满足本地 commit/apply 和已选择的跨故障域持久保护契约；收到 Activate RPC 或目录 owner 字段变化不等于已可服务。

正常业务线性读走 ACTIVE。源 freeze 同时关闭新的权威线性读 admission；请求入队与实际 State 执行前均核验服务 gate，不能因 A 本地仍能完成 ReadIndex 就在交接后返回旧业务前缀。切换前已开始的读取可按原 attempt 完成并线性化于交接前，切换后新请求必须转向新的 ACTIVE。STANDBY 的诊断/显式 stale read 若未来开放必须标记来源和 cursor，不可冒充 ACTIVE 线性读；现有 LOCAL 读不承诺跨切换线性一致。
这使计划交接无需等待每个离线 Learner 的 LOCAL 查询门都 ACK；写安全依靠 committed freeze 与 quorum 交集，不依靠 UI 路由或“全部旧进程都关闭”。

## 取消与失败恢复矩阵

**GRANTED 是向前恢复边界**。之前也不能简单删除操作锁；须确认源 freeze 以及目录 CAS 的真实结果。
这个边界是“B 已取得可能产生新写的权限”，不是“流量已经全部切走”。交接前取消可重新安全授权 A；交接后切回必须先让 A 追上 B 的新数据，再做新的 B→A 操作。

| 故障/取消点 | 恢复动作 |
| --- | --- |
| PRECHECK 不满足或用户取消 | 终止尝试，A 继续服务；保持现有 B 复制流 |
| FREEZING 响应丢失 | 查询 A 本地 Raft freeze 与目录状态；结果未知时不发 B 授权，不直接恢复 A |
| FROZEN/CAUGHT_UP，尚未授予 B | 可继续追平；若中止，目录 CAS 先撤销此次向 B 授权的可能性，再向 A 发更高 epoch 的 ResumeGrant，A 本地提交 Resume 后恢复业务 |
| Resume 与 Grant(B) 竞争 | 同一 expected revision 只允许一个目录决定；迟到 Activate/Freeze/Resume 因 epoch、operation 和阶段不符被拒绝 |
| Grant(B) 提交结果未知 | 查询目录；不以超时推断失败。无法查询则两边保持相应安全门，不猜 owner |
| GRANTED 后 B Leader/进程崩溃 | 仅恢复 B 本地 Raft、重读授权、幂等完成 Activate；A 不自动恢复旧 epoch |
| B 已可写但路由发布/响应丢失 | 从 B Activate 与目录记录恢复 PublishRoute，旧 A 请求明确拒绝；不重新复制覆盖 B |
| Control 重启 | 读取持久操作、A/B/目录证据继续；预算耗尽保持 RECOVERY_REQUIRED，不重置无限重试 |
| 切换后 A 不可用，无法反向追赶 | 历史成功数据已保住不等于新写仍有异地保护；若策略要求第二故障域而无替代副本，B 暂停相应新写，不能以 DEGRADED 隐式降级 |
| 希望切回 A | A 先追 B 的新写到就绪，再执行 B→A 新交接，递增 epoch；不能恢复 A 旧快照覆盖 B 已成功写入 |
| 目标磁盘满、校验错误或传输失败 | 授权前延后/安全恢复 A；授权后只向前修复 B，必要时承认超出停写目标 |

非正常灾难提升后的 A 可能含 B 缺失的分支，不能自动双向合并；先归档隔离旧 A，再从当前权威 B 重新种备。
正常计划切换或授权前恢复 A，复制流都须携带绑定 H 的新 epoch 起点证明，续用 sequence 高水位；备端验证来源授权后才接收新方向/新 epoch。
正常计划切换可在 H 做方向交接，禁止 A→B 和 B→A 同时把导入条目再导出，防止复制环和重复业务应用。

## 计划零丢失与停写 < 1 秒的条件

零丢失指：切换完成后，所有源端已提交业务效果存在于 B 的已持久、已应用前缀中；源端已成功响应的写属于此集合。
它不把 UNKNOWN_OUTCOME 变成失败，也不替业务实现幂等或补偿外部副作用。
证明链为：源 freeze committed → 确定 H → B quorum durable(H) 且 applied(H) → 唯一授权 → B Activate → 路由。

开始 FREEZING 前必须满足：

1. B 已建备、无需全量快照/重启/升级，增量应用吞吐足以追上源新增速率，lag 小于计划预算。
2. A、B、目录的有效 quorum 与稳定配置可用；没有并发成员调整、切主、不可控 GC/磁盘拥堵或已知网络故障。
3. 所有路径的持久写入、网络往返和 apply 延迟在该部署已验证的预算内；不能只凭平均 RTT 预测最坏情况。
4. 编码/业务/快照兼容，B 的业务写门及各直接访问路径都支持 fencing；外部依赖已准备。
5. Client 有剩余 deadline、目标连接/鉴权已预热，支持 epoch 路由和有界刷新；仅 DNS TTL 切流不满足本目标。
6. 预检保留余量；若估计总耗时加余量不能严格小于 1000 ms，返回 SWITCHOVER_NOT_READY，A 继续服务。
7. 交接后必须的同步确认目标和新 epoch 接收能力已准备；其保护生效耗时包含在下列目标激活预算内，不能留到 B 已开放业务之后。

预算公式（各项为此次目标部署的已验证上界/保守预算，不是本项目已测数值）：

```text
T_freeze_commit + T_tail_transfer_and_apply + T_catalog_grant
+ T_target_activate_and_protection + T_route_publish_and_client_refresh + T_margin < 1000 ms
```

`T_gate` 为 A 关闭业务 admission 到 B 开放 admission 的窗口；`T_client` 另测连续请求下客户端可观察的提交中断，包括路由和重试。
以同一验收探针的单调时钟记录事件/请求历史，不能直接相减两台未同步机器的墙钟。不能用最后一次偶然请求与下一次很晚请求推导停服时间。
验收同时记录负载、请求频率、RTT、数据量、lag、队列/磁盘、每阶段耗时、失败次数；没有测试证据就显示 NOT_VERIFIED。

**1 秒是有前提的正常路径目标，不是到点强制开门的安全超时。** 窗口内出现崩溃/分区/持久化停顿必须走恢复矩阵，可能超过 1 秒；不得盲目激活、自动回旧主或无限排队掩盖。
首次基线、长时间追赶在停写窗口外。以后可用有界正确性验收测切换窗口，本轮仍不运行任何测试或 Benchmark。

## 灾难提升：同步保护与旧主隔离均须有证据

自动检测可产生告警/预览，首版不因心跳丢失自动授权 B。授权操作者发起独立 DisasterPromotion，双人审批流后置。

必须先完成：

- **隔离旧写主能力**：有可核验的电源/存储/入口等部署隔离，使旧 A 不可能再形成可服务写主；单纯 DNS、只断 A-B 复制链路或“看不到 A”不算。
  最低隔离须阻止旧 A 形成写 quorum，且不能绕过直接/嵌入式写路径；旧宿主重启/解除隔离前必须核对新 epoch，未经校验不得服务。
- **确认 B 连续可恢复前缀**：B quorum、基线、cursor、摘要完整；明确最后的源观察值与其时间，不能拿 stale lag=0 证明灾难时零丢失。
- **证明所选保护契约**：强同步协议必须证明所有成功/外部可见的记录均属于 B 可恢复前缀，即使 A 已无法提供最终边界也成立；只看旧 lag=0 不够。异步备份缺少这一证据时拒绝零丢失提升，不提供未经批准的强制有损通道。
- **取得存活目录的唯一授权**：写入隔离证据、保护策略版本、恢复 cursor 和更高 epoch，再在 B 本地提交 Activate，发布 route。

没有源隔离证据、没有目录 quorum 或没有完整 B 前缀时返回 RECOVERY_REQUIRED；此时无法声称安全容灾完成。
有界等待到期释放执行资源但保留安全占用和证据。源返回后先隔离/核对并重新种备，不自动抢回业务主。
隔离的具体保守候选：受信云/虚拟化/带外管理停止旧业务实例及旧发布者，验证操作完成并禁止未经新授权自动拉起；将绑定实例/操作的回执与独立状态核验作为证据。不把“发过停止命令”当成功。
协议级 fencing 可作为后续替代，但必须覆盖旧主的权威读写和外部发布；目录加 epoch 或 B 拒绝旧流本身不是全部证据。部署适配选择仍待审。
灾难保护范围现按 Group 显式配置；隔离机制和跨群同步提交协议仍是实施阻塞。没有外部 etcd，也没有已实现的自动 failover。

## 资源、API 与可观察结果

传输复用共享 managed workers，Control 不代理 payload。建议 chunk ≤256 KiB，每流一块 in-flight，整体最多四个流；单基线上限建议 10 GiB，必须预留磁盘/增量保留空间。
源端 pin 数量/字节/期限有界；磁盘水位触发暂停建备或 RESEED_REQUIRED，不牺牲业务 Raft 日志持久性。耗尽行为见执行预算。

拟议（未写入 OpenAPI）：建立/查询 standby、preview/execute switchover、preview/execute disaster-promotion、resume 操作。
所有执行绑定计划、权限范围、operation 和幂等键；不能接受任意 URL/本地路径。普通切换 API 不接受 force 或 allowDataLoss。
异步备份不授权有损灾难提升；不能借普通自动重试降低已选择的保护范围。

MGT 保留 Apple 风格，分开显示业务主备、本地角色、同步状态与复制保护程度。
显示 plan digest/前后状态、当前阶段、可取消/可恢复动作、durable/applied lag、RPO 已知/未知、停写窗口、deadline/重试剩余、故障证据和 cleanup 状态。
提交成功不等于业务切换完成；业务切换完成也不等于备用冗余已恢复。审批流程后置。
