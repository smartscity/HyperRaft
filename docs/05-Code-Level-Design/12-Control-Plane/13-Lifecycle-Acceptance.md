# R3 生命周期、多 AZ 与容灾验收、待决项

Revision R3 — **IN_REVIEW**。[设计入口](07-Deferred-Lifecycle-Contracts.md)。本页是验收计划，不是已执行结果。
全部用例 **NOT_RUN**；build、真实集群、浏览器、Benchmark 均未运行。

## 要求到设计的映射

| 用户要求 | 设计 owner | 验收组 |
| --- | --- | --- |
| 清楚的 Learner/Voter/Leader，调研 JRaft/Aeron | 领域 05、参考 11、Leadership 当前事实 | R |
| 集群内在线 Rebalance、先看效果再执行 | Rebalance 03、追赶 flow 13 | P、R |
| 两个独立 Cluster 持续主备、供容灾与手动发布切换 | 主备 10 | M、D |
| 不引入外部 etcd | 目录 08、模块架构 | C |
| 新 Group 安全创建 | Bootstrap 09 | B |
| 不发生重试风暴、长期隐形卡住 | 执行预算 12 | O |
| 计划零丢失、条件性 <1秒、故障恢复 | 主备 10 | M、D、O |
| 按 Group 配置 AZ/Region 保护；多 AZ 后置，逐 Group 切换 | 领域 06、系统架构 10、配置 13、分批 14 | AZ、O |
| 审批流后置、先审设计、不写代码、不做 Benchmark、Freeze 单独确认 | 审阅入口 07 | 本轮范围检查 |

## 验收用例（全部 NOT_RUN）

| ID | 应证明的行为与证据 |
| --- | --- |
| R-01 | 同一 Node 的多 Group 各自角色；Voter Follower/Candidate/Leader、Learner、removed、未知采样投影正确，不存在 Learner Leader |
| R-02 | Learner 禁止投票/竞选/计入 quorum；Joint 的资格与双多数不被 UI 角色改变；掉线 Voter 仍在配置内 |
| R-03 | 全日志追赶与压缩后快照两路径；乱序/冲突/重复 ACK，match、commit、apply 不混淆 |
| R-04 | 快照安装前后崩溃、校验失败、源持续写入、保留窗口耗尽；不会空 genesis 或提前晋升 |
| R-05 | 人工切主固定目标、只发一次请求；目标实际当选才成功；丢回复后只查询，不改目标/重发；正常 Raft 选举继续 |
| R-06 | 角色/追赶样本缺阶段、混合 term/配置版本或旧 Server 能力不足时显示 UNKNOWN；CAUGHT_UP 只对应固定 barrier，match/commit/applied 与磁盘同步保证分开 |
| R-07 | 目标已是 Leader 时发送 0 次；Learner 或冲突配置不发送；NOT_LEADER 不重新提名；已发送后的 timeout/取消/迟到完成不误报“确定未执行” |
| R-08 | Control 重启、收据落盘与发送之间 crash、响应丢失、迟到请求和旧 completion：不重发、不重置预算；有可核验终结/隔离证据才解除冲突排他，未知状态不关闭正常业务服务 |
| R-09 | term/self-vote 正在持久化不提前显示正式 Candidate；完成后显示“选举中”；PreVote、已自投票不能改投、采样错 incarnation/配置正确表达 |
| R-10 | 准备不触发选举；重复 execute 不产生第二次 Start；准备/执行过期、迟到 HTTP、被归档 operationId 不重新创建可执行旧操作 |
| R-11 | Start 尚未收到时源先退休，随后释放延迟 Start 不产生触发；源异步追赶完成与撤销竞争，退休收据之后无新 TimeoutNow |
| R-12 | TimeoutNow 在网络中延迟，目标先退休，迟到触发被拒绝；目标已消费后退休不声称“从未选举”；两种结果走正确解锁分支 |
| R-13 | 源/目标在触发前后重启，旧 incarnation 的 Start/TimeoutNow/异步完成不能推进新尝试；重启不伪造未执行证明 |
| R-14 | 旧目标永久失联，取得更高任期当前 Leader 的新鲜 ReadIndex 证明后解除旧意图；较大 term 的孤立 Candidate、旧 nonce、旧配置和缓存 hint 均不能解锁 |
| R-15 | 原任期 Leader 仍健康但旧目标不可达：CHECK/超时不自动选举；显式 REVALIDATE_TERM 只触发一次正常选举、无强制赢家，任意合法新 Leader 确认后可再次切主 |
| R-16 | 恢复动作自身丢回复/crash/迟到，所有未决凭据一并核对，不生成恢复重试风暴；无 quorum 或 Joint 时明确阻塞，不缩票、不删锁 |
| R-17 | 历史 INDETERMINATE 与 resolution=TERM_FENCED/retryAdmission=ALLOWED 同时成立；新目标仍需新 id/ticket 与实时预检；后来的自然选举不伪造成旧操作成功 |
| R-18 | Admin v5/v6、Peer v1/v2、旧 UI/Control/Server 升级矩阵；缺能力、旧裸 transfer、旧 TimeoutNow、Rebalance/Drain/嵌入式旁路均不能绕过凭据和排他 |
| R-19 | 进度来源明确：match 为 Leader 对目标的确认，commit/applied 属于目标；异步 ACK 落后不强造跨源数值顺序；无固定目标不报告 CAUGHT_UP，不以新日志末尾替换本次 barrier |
| R-20 | A/C 维持原任期有效多数派、B 持续不可达且旧触发未能撤销：业务可以持续写入，旧治理限制持续保留且原因可见；查询/超时不自动选举，无悬挂执行资源；有效撤销或更高任期确认到达后才解除 |
| R-21 | 显式恢复预检通过后再次丢多数派：恢复请求按预算结束，Raft 不回滚 term/vote 或强制恢复旧 Leader，不能把 30 秒当停写上限；故障恢复后核对全部未决凭据，已提交历史保留，在途未知写不自动重放 |
| P-01 | 预览前后副本/资格/故障域效果与确定性规划一致；未测资源成本为 UNKNOWN，Leader 均衡不被误报 |
| P-02 | 预览后拓扑/成员/策略变化拒绝旧方案；分页固定 revision；执行不重新规划 |
| P-03 | 同 key 同计划找回同操作；不同 digest 冲突；过期/权限变化/篡改/PlanStore 满额均拒绝 |
| P-04 | 执行自身成员变化可继续原计划；第三方冲突停止新增动作；部分完成可恢复且目标不变 |
| P-05 | 有真实客户端写入的同 Cluster Rebalance，正常准备/追赶不中断原 quorum，切主仍需选举；清理只在稳定移除后 |
| C-01 | 系统目录种子清单一致启动、全量重启、无外部 etcd；缺文件不重复 genesis，manifest 冲突拒绝 |
| C-02 | 并发同 ID、条件更新/幂等响应丢失、epoch 单调；只能一个授权结果 |
| C-03 | 目录丢多数派、旧快照恢复、身份不符，禁止新授权；稳定业务的行为符合既定 gate |
| C-04 | 目标城市故障下目录的存活证据与部署承诺一致；不能通过强制单节点缩 quorum 获得成功 |
| B-01 | 五真实 Node：预留、准备、正常选举、Activate、路由、业务写读、全部重启 |
| B-02 | 取消/STARTING 竞争、迟到 prepare/start/activate、部分节点失败或磁盘满，ID/manifest 不变 |
| B-03 | 每个持久阶段 crash/响应丢失，真实恢复；旧协议/格式/能力不足关闭 admission |
| M-01 | 两个独立 Cluster、各 3V+2L；B 预先选本地 Leader，A/B quorum 不混合；业务写只在 ACTIVE 成功 |
| M-02 | 基线+增量及 B majority durable/applied cursor 正确；原生成员/选票不跨群复制；首次唯一备份未就绪不能提前确认受保护新写 |
| M-03 | 批次重放、缺口、冲突、源/目标 Leader 变更、重启/快照恢复，不重复业务效果、不丢 cursor |
| M-04 | A freeze 前成功写入集合与所有已提交前缀均包含于 B，业务 oracle/读取历史吻合；未知结果不被自动重发 |
| M-05 | freeze、Grant、Activate、Publish 每个提交前后 crash/丢回复，恢复矩阵无双写；只有未 Grant 时可安全恢复 A |
| M-06 | Grant(B) 与 Resume(A) 并发只有一方成功；延迟旧 epoch/instance 帧、直接嵌入式写、旧路由均被隔离 |
| M-07 | A→B→A，第二次接管包含 B 新增写；实例日志不归零、流不循环；反向复制失败不能隐式放行不受保护新写 |
| M-08 | 满足已明确环境边界的计划切换，用单调探针和持续写入记录 T_gate/T_client、各阶段预算；报告所有超标，不能只报平均值 |
| M-09 | 预检失败继续由 A 服务；关写后故障允许超出 1 秒但不强制开门；所有服务恢复有持久证据 |
| M-10 | A 永久故障前客户端成功/外部可见写入集合均包含在 B 可恢复持久历史中；仅收到未持久的批次不算确认 |
| M-11 | B/链路中断不隐式降级；权威读/Kafka 可见边界不超前于保护边界，限流与未知结果有界且可恢复 |
| D-01 | A 城市整体不可达但 B/目录可用；无源隔离证明不提升，仅 DNS/网络观测不足 |
| D-02 | B lag=0 的旧采样不能证明灾难零丢失；同步保护须以协议证据恢复成功前缀，不依赖已毁源端返回 H；异步不足则拒绝零丢失提升 |
| D-03 | 可核验的旧主隔离加完整保护证据允许授权；仅 DNS/命令已发送不算隔离；旧 A 重启不可抢主，旧分支归档后重种备 |
| D-04 | 目录也丢 quorum、B 前缀不完整、版本不兼容，明确 RECOVERY_REQUIRED，不伪造容灾成功 |
| O-01 | 客户端/控制面/传输叠加错误与重试风暴，次数/总时限/刷新并发/队列均有上限；UNKNOWN_OUTCOME 不重复提交 |
| O-02 | 持续小进度、action 抖动、Leader 来回变化、Control 重启不清零总预算；显式 Resume 有新有界 attempt/审计 |
| O-03 | Joint/冻结/激活中超时，释放瞬时执行资源但保留正确排他与恢复记录；正常 Group 服务不被诊断错误关闭 |
| O-04 | 磁盘/内存/pin/计划容量耗尽、关闭、旧 completion、清理失败，安全记录不丢、Future 有明确结果 |
| O-05 | 逐 Group 批次并发 1；失败/未知即停止新增 Group，保留部分完成；恢复不重发已完成切换、不自动回滚 |
| O-06 | journal 每个原子发布边界 crash/磁盘满/损坏/旧备份回滚：发送前必须有 SEND_INTENT，解除排他与证明原子保存；未知记录不被容量淘汰，故障不关闭业务服务 |
| O-07 | 20 秒推进+最多 10 秒收尾总计不超过 30 秒；最多 20 轮观察、每轮最多三个定点，多个浏览器合并；到期无悬挂 Future/worker/无界队列 |
| AZ-01 | Cluster 与 Region/AZ/Host 独立映射；同实例跨 AZ 仍只有一个合法 Leader，独立主备才有两个本地 Leader |
| AZ-02 | 同 Region 三 AZ 的 3 Voter 1+1+1，任一单 AZ 故障后成功历史完整且余票可提交；Learner 不算票 |
| AZ-03 | 仅两 AZ 的普通 3 Voter 2+1 不得通过“任一 AZ 零丢失且可用”的保护审查 |
| AZ-04 | 四 Voter 2+2 的未来方案：持久数据跨 AZ，但单 AZ 故障后少于 quorum，拒绝继续提交/强制缩票 |
| AZ-05 | 三 Region 五 Voter 2+2+1，逐个丢失任一 Region；余下三/四票恢复成功历史，不把纯元数据节点算业务票 |
| AZ-06 | 近端保护加远端异步：Region 整体故障时不谎报 RPO=0，不自动有损提升；采样未知不变为零 |
| AZ-07 | 预览绑定拓扑/策略版本；标签漂移、共享物理 Host、能力不足、资源不足明确拒绝或标未知 |
| AZ-08 | Rebalance/Drain/直接成员管理均检查每个中间配置及 Joint 双多数的保护，不只验最终分布 |
| AZ-09 | 保护升级先追平并验证再生效；降低须明确新计划；配置热更/超时不能隐式改变有效提交要求 |
| AZ-10 | 目录与业务分别按故障范围部署；目录 quorum 存活不代替业务数据，Control 需可在存活侧启动 |
| AZ-11 | 零丢失模式拒绝所需副本 sync=false/能力未知；崩溃与重启验证日志、快照及证据真实持久，不能只靠 ACK 计数 |
| U-01 | Apple 风格浏览器/CLI 同一 API：固定预览、角色解释、主备/lag、未知 RPO、恢复与取消边界、权限；无双人审批伪称 |
| U-02 | S1 状态分页 viewId 失效、未知进度和大于 JS 安全整数的 index 正确显示；“选举中”、业务就绪、历史未知和再次准入分别表达 |
| U-03 | 正常超时只核对/撤销，显式重新选举必须有独立权限和清楚的写入影响说明；旧 UI 不偷偷调用新 mutation，拒绝缺 key/越权/伪造证据 |
| U-04 | 默认单列角色、独立同步状态，Learner 追平不变 Follower；match/目标/applied 文案与详情 commit 对应，未知值不补零，原因和样本时间可见；人工切主不生成 Rebalance 计划，刷新/查询不触发选举或恢复循环 |

实际验收须使用独立进程、真实网络/持久化、故障注入与请求历史；in-process/mock 仅辅助，不能代替。
计时 M-08 是未来有界切换正确性/时延验收，不是本轮执行授权，也不等同正式性能 Benchmark。

## 未决项、owner 和阻塞范围

| ID | 未决项 | owner / 解决时点 | 影响 |
| --- | --- | --- | --- |
| Q-01 | 内置目录 Group 的部署、Node 身份及符合所选保护的投票故障域 | 架构/部署方，创建/DR 实施前 | 创建/独立实例仲裁；不阻塞单实例角色展示，不能假定第三地点已存在 |
| Q-02 | 保护范围按 Group 配置已明确；同步提交/可见边界及灾后新写保护仍需详细契约 | Runtime/Consensus/State，DR 实施前 | R2 异步默认撤回；阻塞跨群保护实现，不再重复询问是否需要零丢失 |
| Q-03 | 源 Cluster 灾难隔离证据如何获得与验证 | 部署/安全/Runtime，在灾难提升实现前 | 阻塞不可达源的安全提升，不阻塞已有 freeze 证明的计划交接 |
| Q-04 | 确定性命令、快照一致性、无外部重复副作用 | 应用/Runtime，建备实施前 | 阻塞对应业务开启 DR |
| Q-05 | 带实例/epoch/cursor 的帧、日志/快照/系统元数据版本及恢复规则 | Core/Transport/Storage，下一次详细契约评审 | 阻塞代码；不允许借“实现细节”隐藏协议变化 |
| Q-06 | Rebalance 规范 digest 编码、计划 API 和升级矩阵 | Control/Client/协议 owner，S2 详细契约评审 | 阻塞 S2 新 API 实现；S1 角色/切主摘要与升级矩阵现见 16/17/Transport S1 提案 |
| Q-07 | <1秒各阶段预算与真实目标部署证据 | Runtime/Client/验收方，实施后限定正确性验收 | 阻塞时延承诺，不阻塞零丢失安全设计 |
| Q-08 | 推荐拓扑、两 AZ 丢失后的可用性要求、跨 Region 可选范围 | 架构/部署方，未来多 AZ 审阅 | 多 AZ 实施后置，当前 3V+2L 无变化 |
| Q-09 | 目录后置时单 Control 的 PlanStore/排他持久化、无旁路执行和 API 契约 | Control，S2 审阅 | 预览绑定不能直接照搬 R2 catalog revision 或绕过依赖 |
| Q-10 | S1 角色一致采样/能力协商、单次凭据/发送账目、退休/更高任期证明和 journal/升级契约 | Runtime/Transport/Control，见 [S1.4](15-Learner-And-Single-Transfer-Review.md) | 具体方案已补齐、待审；既定角色和单次尝试方向不重开，不代表现有能力或实现许可 |
| Q-11 | 是否保留显式 REVALIDATE_TERM 作为人工恢复出口；接受可能中断该 Group 写入、故障下无固定恢复上界 | 用户审阅 S1.4；Runtime/Control 按批准范围实施 | 未确认不实施；不采用时，业务健康但旧目标持续失联/任期不变，可能长期不能再次切主 |

当前包不是“可立即施工”的已批准规格。未决项按能力隔离，不用未来多 AZ 阻塞无关展示改进，也不为赶进度跳过首批的 API/持久化决策。
后续按[能力审阅顺序](14-Capability-Review-Queue.md)：S1 分别审阅副本状态展示、人工主动切主 → S2 Rebalance 预览/执行绑定 → S3 安全创建；多 AZ/跨群 DR 后置。每批先审再授权实现，审批流和 Control 多实例 HA 不自动进入范围。

## 本轮文档复审与证据

- 方向：已删除现行提案中的外部 etcd 适配器、Legacy 分类、停写后全量搬迁与每次切换重建 Raft。
- 职责：内置目录拥有授权；本地 Raft 拥有组内安全；独立流拥有跨群复制；Control 不拥有业务状态。
- 模式：State、Value Object、Command、Policy/Strategy、Adapter、既有 Factory；拒绝单一可变大角色枚举和通用工作流引擎。
- R3：拓扑与逻辑 Cluster 分开；保护策略为明确 owner，评估用 Policy/Specification；不向 Runtime 增字段或引入 RegionManager。数据安全与选举可用性分别审查。
- 代码、测试、build、Benchmark：NOT_RUN/未修改，仅文档；Architecture Freeze 未执行。
- 文档链接、围栏、差异与图示检查结果由本次提交说明记录；不复用 R1 的计数或历史 Gates PASS。
