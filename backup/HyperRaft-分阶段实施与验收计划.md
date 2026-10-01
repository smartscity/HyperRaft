# HyperRaft 分阶段实施与验收计划

> 目标：先完成全部约定范围内的生产代码并编译通过，再集中实施单元测试、协议正确性验证、真实集成测试和性能优化；最后在**独立仓库**实现小型交易所账户 Example，通过业务链路做端到端集成测试及压测。
>
> 状态：执行计划草案。该计划根据现有 HyperRaft 架构、`13-Delivery-Phases.md`、Correctness 约束和已提供的 Flow 文档重新组织；**不是**声称当前代码已实现或历史 P0 已验证。

## 一、阶段总览

| 阶段 | 主题 | 核心产出 | 进入下一阶段的门禁 |
|---|---|---|---|
| **0** | **设计收敛与历史问题复核** | 冻结基线、逐项 P0/P1 对照、实现任务与验收矩阵 | 无未决设计级 P0；所有历史问题均有证据或明确阻塞状态 |
| **1** | **全部生产模块编码** | 全模块生产代码、配置、观测埋点、必要资源；**不写新单测/集成测试** | 全模块真实编译、依赖/静态架构检查通过；功能仅声明“代码完成” |
| **2** | **低成本模型单元测试** | 单测、属性测试、覆盖及缺陷闭环 | 关键不变量测试全绿，无未处理的安全性缺陷 |
| **3** | **协议仿真与确定性故障验证** | 模拟器、种子可复现的状态机/故障用例 | Raft/并发/恢复核心不变量通过 |
| **4** | **HyperRaft 自身真实集成测试** | 真实多节点集成测试及故障注入 | 核心流程、恢复、变更、降级、Sink 端到端用例通过 |
| **5** | **Benchmark、调优与长稳验证** | 可复现基准、性能画像、回归阈值、长稳报告 | 正确性不倒退，达到预先约定的性能与稳定性目标 |
| **6** | **独立交易账户 Example 仓库** | 小型交易所账户系统、业务集成测试与业务压测 | 业务守恒、幂等、恢复、故障场景及吞吐指标均达标 |
| **7** | **发布与持续回归** | 版本候选、兼容性/运维文档、CI 分层门禁 | 发布检查清单全部签署、可复现构建 |

**重要边界**：阶段 1 只要求实现并编译，**绝不把编译通过等同于正确性通过**。阶段 2 使用便宜模型生成初稿可以降低成本，但所有失败由生产代码修复，不修改断言迎合错误实现。阶段 0 的测试矩阵可以先写**文档**，测试代码从阶段 2 才开始。

## 二、阶段 0：设计收敛与历史问题复核（编码前强制执行）

### 0.1 确立唯一的设计基线

按 `docs/00-README.md` 顺序审查：PRD/TRD → 术语/领域 → 系统/模块 → 类与数据结构 → Thread/Agent → Raft Protocol → Correctness → Performance → Observability → Control Plane/Flows。明确每一设计主题的 Source of Truth，清理旧版与新版同名、重复的协议文档和 UML，不能仅靠文件名决定删除。

### 0.2 历史数十项问题逐项复核

此前讨论中提到历史 `P0-01～P0-52` 和实现门禁清单。**必须拿到其原始问题记录及对应设计版本**才能逐项判断；目前提供的设计 ZIP 不能替代完整的历史问题原始台账，不应凭记忆批量标记“已修复”。

建立 `docs/reviews/00-Historical-Issues-Audit.md`，每个问题固定记录：

`Issue ID | 原因/故障场景 | 严重程度 | 旧版位置 | 新版权威设计位置 | 设计状态 | 代码模块/类 | 必测 Case ID | 验收证据 | 责任人`

状态严格区分：**未解决 → 设计已解决 → 代码已实现 → 测试已验证**；不允许将“设计已解决”写成“修复完成”。特别复核已讨论的重要边界：Runtime 输出在线/重放一致性、EventProfile 持久绑定、恢复 SEALED 校验、Joint Consensus、ReadIndex Batching、Durability ACK、Cursor/Replay、旧 Owner fencing、控制面幂等与不确定结果恢复。

### 0.3 冻结可执行验收契约

- 标定首版必做/未来版本：**ReadIndex Batching 是 v1 必做**；LZ4 首发，gzip 等仅预留 SPI；可选 DSL 不应阻塞核心 SDK，除非另行决策。
- 每项架构能力必须绑定生产模块、关键数据结构、Flow/UML、至少一个验收 Case；明确 Client SDK 与 Control Plane 边界、Agent/Queue 所有权及持久化契约。
- 在性能测试之前约定场景和目标值（包括硬件、JDK、数据量、durability、消息大小、分组数）；尚未确定的数值标为 **TBD，禁止假定已经达标**。

**交付物**：设计基线版本、历史问题审计表、模块开发清单、测试追踪矩阵、首版范围及性能验收规格。

**门禁 G0**：无未决设计级 P0；历史问题全部已核查或列出明确阻塞项且不得带阻塞性 P0 开发；所有关键协议和 Agent 所有权有唯一文档。

## 三、阶段 1：全部模块生产代码一次性完成（只编译，不写测试）

> “一次性完成”指**阶段结束时所有首版生产模块齐全**，并非建议一个大 PR 或不分依赖顺序盲目并行。内部按照依赖分批提交，每批编译；阶段内禁止新增单元/集成测试代码。

建议编码顺序（不改变阶段目标）：

1. **契约与基础能力**：Gradle 多模块边界、公共 API、Group/Node 标识、Command/Query/Response、错误模型、Codec、配置及版本兼容契约。
2. **协议核心**：GroupMembership/配置日志、Replica 状态、PreVote/Vote、Replication、current-term Commit、Joint Consensus、ReadIndex Batching、幂等请求协议。
3. **数据通道**：Aeron Transport、NodeDiscovery、WAL/Segment、Storage/Durability、Snapshot、校验和、LZ4 及其他压缩算法的扩展接口。
4. **运行时与应用状态**：ReplicaAgent、StorageAgent、StateAgent、Snapshot 与 Recovery 执行、OwnedBuffer/有界队列、StateMachine 私有状态及生命周期、确定性 apply/query 和多 Group 分配。
5. **事件投递**：Runtime 自动输出、可恢复 EventEnvelope/EventPosition、EventSink SPI、RealTimeSinkAgent/AsyncSinkAgent、SinkCursorStore、replay 和 ownership fencing；不得在 replay 中产生外部副作用。
6. **SDK 与控制面**：连接/路由/请求超时和不确定结果、Client SDK、Membership/Leadership 操作、Control Plane Admin API/CLI、权限、操作状态和对账恢复。
7. **运维与观测**：生产路径埋点、Prometheus 导出、诊断、健康检查、关闭/排空、基本仪表板定义；这些不推迟到测试之后才补。

以上是**责任域**，具体 Gradle 模块名称以阶段 0 冻结的 `05-System-Architecture/04-Module-Architecture.md` 为准，避免为了排期擅自新增与原设计冲突的模块。

**代码规则**：不存在用 `TODO`、抛 `UnsupportedOperationException`、假 ACK、空实现替代必做能力来骗过编译的情形；排除的未来能力显式声明。使用同一包命名、依赖方向和现有代码规范；交叉接口先冻结后实现。每个子模块至少完成静态/架构检查和 `compileJava`/对应编译任务，最终执行全模块构建的**跳过测试执行**模式。需区分 `testClasses` 等测试代码编译任务，不要把阶段 2 的工作提前误算进去。

**交付物**：全生产代码、模块依赖图、配置示例、已知未验证风险表、可复现编译命令。

**门禁 G1**：全量生产模块编译通过、静态依赖/架构校验通过；与 G0 模块清单逐项匹配；不得声称功能/性能验收通过。

## 四、阶段 2：便宜模型完成单元与属性测试

将阶段 0 的 `Case ID` 按模块分发给低成本模型，以**小批量、单模块、明确断言**方式写测试；主模型负责审查测试意图、公共 Fixture 及失败归因。建议优先覆盖：

- **Raft**：任期和投票持久化、日志匹配、commitIndex/appliedIndex、Joint Consensus、旧任期日志、ReadIndex Batch 的新鲜 quorum/过期与 Leadership 失效。
- **存储与并发**：DurabilityCompletion 代际隔离、CRC/损坏和截断、Buffer 所有权、队列满时退避、Snapshot 一致切点与恢复。
- **业务边界**：幂等 RequestId、Runtime 输出在线与 replay 一致、SinkCursor 连续确认/所有权 fencing、配置与 Codec 兼容性。

测试必须是可独立执行、确定性的。禁止为了通过测试修改生产语义、隐藏失败或直接 mock 掉被验证的不变量。覆盖率是辅助指标：以关键分支和不变量覆盖为准，不追求无意义的统一百分比。

**交付物**：模块单测、属性测试、失败用例记录、问题修复 PR。

**门禁 G2**：高风险不变量 Case 全绿；重复执行稳定；历史 P0 的相关单测具备可追踪证据。

## 五、阶段 3：协议仿真与确定性故障验证

在 `hyperraft-simulator` 中执行可复现的**协议级**验证，而不是用真实网络的随机睡眠模拟正确性：

- 控制逻辑时钟、消息丢失/重排/重复、节点重启、磁盘完成乱序、Leader 变更、分区与恢复。
- 断言 Election Safety、Log Matching、Leader Completeness、状态机顺序与 Commit/Apply 隔离；覆盖 Joint Consensus、Snapshot/恢复、ReadIndex Batching 和超时取消。
- 记录 `seed + 版本 + 事件轨迹`，失败可一键重放；发现竞态立即回阶段 1 的生产代码修复，并回归阶段 2。

**门禁 G3**：协议不变量和预定故障组合通过；无不可重现的阻塞性失败；保留失败种子回归库。

## 六、阶段 4：HyperRaft 自身真实集成测试

在主仓库独立 `hyperraft-integration-tests` 模块，以**真实组件**组建至少三节点集群（真实 Transport、Storage、Agent、StateMachine；必要时多进程）。最小 Fixture：`start / awaitLeader / submit / query / stopNode / restartNode / awaitConvergence / assertState`。

场景按链路组织：

1. 冷启动与 Group 独立选主 → 写入复制/持久化/提交/顺序 Apply → SDK 重试与响应契约。
2. Follower/Leader 宕机恢复 → WAL/Verified Snapshot + suffix → 增量追赶/远端 Snapshot → 不确定尾部处理。
3. Learner/成员变更/Joint Consensus → Leadership Transfer → Node drain/部分失败恢复 → Control Plane 幂等 operation。
4. 线性一致读、**ReadIndex Batching** 的并发合并/共同新鲜屏障/排队/超时；允许的显式 Stale/Bounded-Staleness 策略。
5. Event → 独立 Matching Group、异步 Kafka 适配路径（需要外部依赖的用独立测试 profile）；下游已 ACK、源节点重启、Cursor 未更新时不丢事件，依靠下游幂等防重。
6. 多 Group 并发、背压、磁盘故障、网络分区、旧 Agent completion fencing、服务就绪/诊断与观测。

必须分别判断**协议正确性**、**应用结果正确性**和 **Sink 投递语义**；Matching Cluster 不能计入 Account Group quorum；不保证跨系统原子 Exactly Once。

**门禁 G4**：关键路径、恢复和故障场景全绿；每个历史 P0 均映射到实际验证证据（必要时用阶段 2/3 证据补充）。

## 七、阶段 5：Benchmark → 优化 → 长稳

在主仓库单独 `hyperraft-benchmarks` 模块，先固定版本、硬件、JDK、线程数、压缩与 durability 配置，再建立**可重复基线**，严禁只报告最优 TPS。

- **微基准**：Codec/LZ4、WAL append/fsync、队列 handoff、序列化、StateMachine apply/query。
- **链路基准**：单/多 Group proposal→commit→apply、3/5 节点吞吐与 P50/P95/P99/P99.9、ReadIndex 单笔与 Batch 对比、Snapshot/replay、Sink backlog/recovery。
- **成本与稳定性**：CPU、堆/堆外内存、allocation/op、GC、持久化尾延迟、队列积压、长稳与反复 leader 切换。

针对瓶颈按 **基准 → 火焰图/指标 → 单点修复 → 单测/仿真/集成回归 → 复测** 闭环。不得以放宽持久化契约、减少真实副本或关闭必要检查冒充优化。JRaft 比较时确保语义、durability 与部署参数一致，避免不公平结论。

**门禁 G5**：达到阶段 0 事先确定的性能/资源预算和长稳目标；没有安全性回归；归档完整配置、原始结果与优化记录。若目标未定，报告基线而**不宣称性能验收通过**。

## 八、阶段 6：独立仓库小型交易所账户 Example 与业务验收

> **不放在 HyperRaft 主仓库。** 用户后续会提供完整的业务 Example；以下只是基于当前已讨论的账户→撮合链路给出的**暂定验收框架**。收到业务规格后，以该规格调整表、命令、精度、流水、撮合接口及验收 Case，不能擅自假定最终业务模型。

独立仓库建议 `hyperraft-exchange-example`（名称可调整），以 HyperRaft 发布 SDK/版本依赖接入，**不允许直接依赖内部 Agent**。结构建议：`account-service/`、`matching-adapter/`、`exchange-scenarios/`、`exchange-integration-tests/`、`exchange-benchmarks/`、`README.md`。

业务链路：开户 → 充值/入金（以 Example 规则为准）→ 下单预占/冻结 → Account Group 提交并 Apply → Runtime 可重放输出 → 独立 Matching Group → 成交/撤单事件或回执 → Account Command 更新状态 → 对账/余额查询。

- **业务正确性**：资金/资产守恒、可用+冻结约束、非负与精度、重复请求与乱序事件、同一订单多次回报、幂等处理和账户隔离。
- **业务故障集成**：冻结成功而消息未投递、Matching 已成功但 Cursor 未更新、重复投递、账户 Leader 故障、撮合故障/恢复、分区、Snapshot/replay 后对账一致。
- **业务压测**：开户量、活跃账户、订单/秒、账户热点、账户与 Matching Group 数、端到端下单至确认延迟、跨 Group 消息积压、故障恢复时间；固定数据规模与机器规格。

特别指出：HyperRaft 单 Group 线性一致**不自动提供跨 Group 账户与撮合的原子事务**。Example 必须在业务层定义中间状态、补偿/重试、对账不变量和最终完成条件。

**门禁 G6**：业务 Case 通过，故障后账实一致，指标达到另行确认的业务目标；输出复现脚本和端到端性能报告。若发现 HyperRaft 核心问题，回主仓修复，并重复阶段 2–5 对应回归。

## 九、阶段 7：发布与持续回归

建立分层 CI（测试代码从阶段 2 起逐步启用）：PR 执行编译、架构检查、关键单测、集成 smoke、benchmark smoke；Nightly 执行完整单测、仿真种子、集成、性能回归；Release 执行完整故障验证、长稳、升级/恢复/兼容性检查和 Example 业务验收。

发行包必须包含 SDK 使用与版本兼容说明、Control Plane 操作手册、关键仪表板/告警建议、故障诊断和恢复 SOP、已知限制。业务 Example 独立版本发布，仅记录它所验证的 HyperRaft 版本及构建参数。

## 十、推荐任务与验收文件布局

```text
docs/
  13-Delivery-Phases.md                  # 更新为本计划的阶段索引（不要保留冲突的旧阶段编号）
  reviews/
    00-Historical-Issues-Audit.md       # 历史 P0/P1 逐项复核，须由原始记录填充
    01-Design-Freeze.md                 # 设计冻结决定和排除项
    02-Requirement-Test-Traceability.md # 模块/能力 → 不变量 → Case → 结果
  acceptance/
    00-Phase-Gates.md                   # G0~G7 的验收状态和证据链接
    01-Performance-Baselines.md         # 性能测试条件/目标/原始结果
    02-Release-Checklist.md

# 主仓在阶段 2~5 逐步建立：
hyperraft-simulator/
hyperraft-integration-tests/
hyperraft-benchmarks/

# 完全独立的仓库（阶段 6）：
hyperraft-exchange-example/
```

### 三条执行纪律

1. **不跳门禁**：阶段 0 的设计风险不靠“后面多测测”解决；阶段 1 的 compile-green 不等于 released-ready。
2. **缺陷闭环**：单测、仿真、集成或压测失败都回到责任模块修复生产代码，再跑受影响的前序验证；每个历史问题最终必须落到可核对证据。
3. **控制成本而非削弱验证**：低成本模型主要负责批量单测与 Fixture，复杂协议、安全性评审及跨模块缺陷由更强模型复核；不要用模型生成的覆盖率数字替代实际执行结果。
