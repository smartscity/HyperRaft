# R3 生命周期、多 AZ 与容灾验收、待决项

Revision R3 — **S1/S2 已批准实现与验收；其他 R3 范围 IN_REVIEW**。[设计入口](07-Deferred-Lifecycle-Contracts.md)。本页是验收计划，不是已执行结果；当前执行证据见 [22](22-S1-S2-Implementation.md)。
此清单定义场景，不把每个复合场景默认记为通过。S1/S2 已执行的测试、真实网络/进程和浏览器证据及其覆盖限制，以 [22](22-S1-S2-Implementation.md) 为准；创建、多 AZ、容灾场景仍为 **NOT_RUN**。Benchmark NOT_RUN。

## 要求到设计的映射

| 用户要求 | 设计 owner | 验收组 |
| --- | --- | --- |
| 清楚的 Learner/Voter/Leader，调研 JRaft/Aeron | 领域 05、参考 11、Leadership 当前事实 | R |
| 集群内在线 Rebalance、先看效果再执行 | Rebalance 03、追赶 flow 13 | P、R |
| S2.1 预览效果、执行绑定、状态变了怎么处理 | Rebalance 03、审阅卡 18、预算 12 | P、U |
| S2.2 API、持久化、重启/未知结果与并发校验 | Control 19/20、Runtime 08、Transport 06、Storage hosting v2、审阅卡 21 | P、U |
| 两个独立 Cluster 持续主备、供容灾与手动发布切换 | 主备 10 | M、D |
| 不引入外部 etcd | 目录 08、模块架构 | C |
| 新 Group 安全创建 | Bootstrap 09 | B |
| 不发生重试风暴、长期隐形卡住 | 执行预算 12 | O |
| 计划零丢失、条件性 <1秒、故障恢复 | 主备 10 | M、D、O |
| 按 Group 配置 AZ/Region 保护；多 AZ 后置，逐 Group 切换 | 领域 06、系统架构 10、配置 13、分批 14 | AZ、O |
| 审批流后置、先审设计、不写代码、不做 Benchmark、Freeze 单独确认 | 审阅入口 07 | 本轮范围检查 |

## 验收场景清单（执行证据见 22）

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
| P-02 | 预览后外部成员/相关库存、标签、策略与效果基线变化拒绝旧方案；分页固定 revision；执行不重新规划 |
| P-03 | 同 key 同计划找回同操作；同计划换 key 不二次执行，不同输入冲突；未受理计划过期/权限变化/篡改/PlanStore 满额均明确拒绝 |
| P-04 | 执行自身成员变化可继续原计划；第三方冲突停止新增动作；部分完成可恢复且目标不变 |
| P-05 | 有真实客户端写入的同 Cluster Rebalance，正常准备/追赶不中断原 quorum，切主仍需选举；清理只在稳定移除后 |
| P-06 | 计划分页/过滤不改变执行范围，局部执行须新预览；原计划目标/摘要不被刷新改写；正常日志进度与 term 变化不会直接判失效，但必须重检当前安全条件 |
| P-07 | 相关成员版本变化后又改回仍拒绝旧计划；其他 Group 改变预计 Node 数量时失效；完全无关依赖变化不触发全局失效 |
| P-08 | 目标离线/容量不足：受理前无远端 mutation，运行中有界等待或结束；不暗换 Node，已完成部分保留，未知估计不伪造为零 |
| P-09 | TTL 控制首次受理，过期后重复请求找回已受理 operation；运行超时不无限续期；显式 Resume 不改目标、不跳过外部冲突或旧在途命令证明 |
| P-10 | 多 Group 计划逐组推进，共享总期限；后续 Group 外部变化/前项失败/未知时停批，保留已完成结果，无整批原子性或自动回滚伪称 |
| P-11 | 本操作成员变化需可关联证据；外部状态恰好等于计划下一步不冒领；在观察与 mutation 受理之间改变配置，服务端条件校验拒绝旧动作 |
| P-12 | 必要切主许可 0/1、候选集合、实际 Voter/追赶检查和单次目标绑定生效；Resume/重启不重置次数；待移除节点变 Leader 时不越过许可；先切主再移除/降级 Leader；未知时绝不自动 REVALIDATE_TERM |
| P-13 | PlanStore plan→operation/排他与发送记录各落盘边界 crash、满额、损坏/丢失、重启；不创建空状态绕过旧执行，不淘汰未决已接受计划，不重放未知 mutation |
| P-14 | Rebalance 的 CLI/旧无 body HTTP 不能绕过计划绑定；Drain、独立成员管理、嵌入式直调等路径不能绕过共享 Group 排他/远端条件检查；暂未适配时明确缺能力 |
| P-15 | 规范摘要对 JSON 属性顺序稳定、对有序数组/预算/范围变化敏感；重复 key、非法 UTF-8、大整数、长度/深度/未知字段及 16 KiB/1 MiB 边界明确拒绝 |
| P-16 | create/execute/recovery 响应丢失与并发双击只对应一个持久对象；同计划换 key/用户不重复执行；新 key 的并发恢复与过期 operationRevision 拒绝；GET 不触发远端动作 |
| P-17 | blob、根 image、manifest 的写入/force/rename/目录 force 各边界 crash；原子 plan→operation/guard/key 和 SEND_INTENT 无缺口；孤儿 blob 不可执行，丢失已引用文件关闭治理 |
| P-18 | 重启先恢复全部跨能力 guard 再开放 admission；不自动 Prepare/Start/Retire/Resume/选举；可信无 SEND_INTENT 时可结束无须等待失联目标，发送事实不得回退；可能已发送不得据 phase 清锁；时钟不可恢复不续期 |
| P-19 | 远端完成而本地结果未落盘：有 ticket 关联证据则跳过已完成步；失去关联但已隔离且稳定则允许 CLOSE/重新预览，保留历史 UNKNOWN，不冒认相同集合为自身结果 |
| P-20 | Start 与 Retire 并发、owner 检查与 append/hosting 发布间竞态、旧 completion 迟到：最多一次委托；ACCEPTED_PENDING 不误报未执行，Future 取消不撤销已发出的磁盘写 |
| P-21 | 成员 config index/digest 与 hosting epoch/revision 的 ABA、自然选主和目标重启；在 owner 受理点拒绝过期值；故障待移除 Voter 不因无法在线提供 incarnation 而阻止合法成员移除 |
| P-22 | 源 Leader 丢失、较高 term 的孤立 Candidate、真实新 Leader quorum/稳定配置分别处理；Node 本地 create/destroy 未知不能用其他节点任期解锁；新 incarnation 还需完成存储恢复与旧 owner 隔离 |
| P-23 | Runtime 结果丢失、日志已压缩、hosting lastMutation 被覆盖时不伪造历史；CONFIGURATION/业务 Snapshot 不新增操作字段；实际稳定与旧命令无未来效力分别提供证据 |
| P-24 | S1 子动作父占用先落盘、子结果先于父完成；各跨文件边界 crash 重建占用并集，无自锁/双发/子凭据遗失；Rebalance 不自动调用任期恢复 |
| P-25 | 候选/记录/blob/Node ticket 窗口满额有界拒绝；未决不淘汰；完成证据有预留空间；GC 不把已消费计划改回候选，归档后旧 execute 返回未知而不重建 |
| P-26 | hosting v1→v2 显式迁移保留 tombstone，状态/revision/lastMutation 原子发布；tombstone 后 crash 只恢复既有清理；缺文件、旧备份、身份冲突与旧二进制回滚拒绝 |
| P-27 | Admin v5/v6/v7、Peer S1 v2、Control/MGT/CLI/嵌入式旧新矩阵；新旧格式未知/截断/尾随字段、64 KiB frame 超限、NON_SYNC/UNKNOWN 持久性均不得静默降级治理 |
| P-28 | CHECK/RETIRE 在 30 秒/20 轮先耗尽者结束，源/目标持续失联不挂 worker/Future；guard 留有原因和可执行恢复入口；无 quorum/存储损坏不靠超时强制解锁 |
| P-29 | 并发外部 Group 改变数量预测依赖：Control 已知版本在 dispatch 前拒绝，远端尚未观察到的变化在下一检查时停新动作；已接受步骤安全收尾，不声称跨 Group 原子效果 |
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
| U-05 | S2 预览 Node/Group 前后数量、临时峰值、选主许可、未知估计/安全阻塞分开；5→6→5 副本示例不等于票数变化；执行范围可见，计划失效有旧/新值，部分完成与 cleanupPending 不显示全部成功 |
| U-06 | S2.2 分别显示历史结果、当前限制、缺少的证明、CHECK/RETIRE/RESUME/CLOSE 条件与预算；重启找回原任务，历史未知但已安全解除时允许新预览；不会显示“超时即可强制解锁” |

实际验收须使用独立进程、真实网络/持久化、故障注入与请求历史；in-process/mock 仅辅助，不能代替。
计时 M-08 是未来有界切换正确性/时延验收，不是本轮执行授权，也不等同正式性能 Benchmark。

## 未决项、已解决决策、owner 和阻塞范围

| ID | 未决项 | owner / 解决时点 | 影响 |
| --- | --- | --- | --- |
| Q-01 | 内置目录 Group 的部署、Node 身份及符合所选保护的投票故障域 | 架构/部署方，创建/DR 实施前 | 创建/独立实例仲裁；不阻塞单实例角色展示，不能假定第三地点已存在 |
| Q-02 | 保护范围按 Group 配置已明确；同步提交/可见边界及灾后新写保护仍需详细契约 | Runtime/Consensus/State，DR 实施前 | R2 异步默认撤回；阻塞跨群保护实现，不再重复询问是否需要零丢失 |
| Q-03 | 源 Cluster 灾难隔离证据如何获得与验证 | 部署/安全/Runtime，在灾难提升实现前 | 阻塞不可达源的安全提升，不阻塞已有 freeze 证明的计划交接 |
| Q-04 | 确定性命令、快照一致性、无外部重复副作用 | 应用/Runtime，建备实施前 | 阻塞对应业务开启 DR |
| Q-05 | 带实例/epoch/cursor 的帧、日志/快照/系统元数据版本及恢复规则 | Core/Transport/Storage，下一次详细契约评审 | 阻塞代码；不允许借“实现细节”隐藏协议变化 |
| Q-06 | Rebalance 规范 digest 编码、计划 API 和升级矩阵 | Control 19、Transport 06，S2.2 | **具体提案已补齐、IN_REVIEW**；批准前阻塞新 API/协议实施，不等于仍无设计 |
| Q-07 | <1秒各阶段预算与真实目标部署证据 | Runtime/Client/验收方，实施后限定正确性验收 | 阻塞时延承诺，不阻塞零丢失安全设计 |
| Q-08 | 推荐拓扑、两 AZ 丢失后的可用性要求、跨 Region 可选范围 | 架构/部署方，未来多 AZ 审阅 | 多 AZ 实施后置，当前 3V+2L 无变化 |
| Q-09 | 单 Control PlanStore/执行意图的 crash 原子性、容量、步骤关联、服务端条件校验与无旁路排他 | Control 20、Runtime 08、Storage hosting v2，S2.2 | **具体提案已补齐、IN_REVIEW**；未知历史在未来效力隔离且效果稳定后可结束，节点不可达/损坏仍有维护边界；批准与故障验证前不宣称能力可用 |
| Q-10 | S1 角色一致采样/能力协商、单次凭据/发送账目、退休/更高任期证明和 journal/升级契约 | Runtime/Transport/Control，见 [S1.4](15-Learner-And-Single-Transfer-Review.md) | 具体方案已补齐、待审；既定角色和单次尝试方向不重开，不代表现有能力或实现许可 |
| Q-11 | 显式 REVALIDATE_TERM 作为最后人工恢复出口，执行前提示写入影响，绝不自动触发 | **已解决：用户批准 R3-S1.4 恢复行为，2026-10-20** | 不再重复询问采用与否；具体协议与实现授权独立，Rebalance 不自动调用 |

当前包不是“可立即施工”的已批准规格。未决项按能力隔离，不用未来多 AZ 阻塞无关展示改进，也不为赶进度跳过首批的 API/持久化决策。
后续按[能力审阅顺序](14-Capability-Review-Queue.md)：S1.4 恢复行为与 S2.1 行为已获对应范围批准 → 当前 S2.2 详细契约 → S1/S2 一致性复审/实施范围交接；S3 安全创建和多 AZ/跨群 DR 另行审阅。每批先审再授权实现，审批流和 Control 多实例 HA 不自动进入范围。

## 本轮文档复审与证据

- 方向：已删除现行提案中的外部 etcd 适配器、Legacy 分类、停写后全量搬迁与每次切换重建 Raft。
- 职责：内置目录拥有授权；本地 Raft 拥有组内安全；独立流拥有跨群复制；Control 不拥有业务状态。
- 模式：State、Value Object、Command、Policy/Strategy、Adapter、既有 Factory；拒绝单一可变大角色枚举和通用工作流引擎。
- R3：拓扑与逻辑 Cluster 分开；保护策略为明确 owner，评估用 Policy/Specification；不向 Runtime 增字段或引入 RegionManager。数据安全与选举可用性分别审查。
- S2.2：Control 持久意图与 Runtime/Server 步骤 gate 分别拥有状态；State/Command、Value Object、Policy/Adapter；复用现有串行 owner，拒绝通用流程引擎；历史追踪不扩展 Raft 成员日志/业务 Snapshot，hosting v2 格式变更显式列出。
- 代码、测试、build、Benchmark：NOT_RUN/未修改，仅文档；Architecture Freeze 未执行。
- 文档链接、围栏、差异与图示检查结果由本次提交说明记录；不复用 R1 的计数或历史 Gates PASS。
