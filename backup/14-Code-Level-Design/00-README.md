# 14 · HyperRaft Code-Level Design

**用途：**把现有模块、领域对象和 Agent 模型落实为 Java 包、具体核心类、方法签名、状态转换和异常路径。这里不是新的 AGENTS 规则，也不是另一套模块架构。

**基线：**当前工作树及用户保留的未提交修改；历史 LLD 基线记录见 [25](25-Validation-Report.md)。2026-10-01 Snapshot API 增量版的 [复审入口](27-Revision-Review.md)与 MVP0 [评审树](../uml/12-MVP0-Core-Raft-Review-Tree.md)同步。本轮是设计交付，不包含生产 Java 实现；文中的 Java 声明用于冻结接口，省略的方法体不是实现完成的证据。

## 1. 与既有文档的边界

| 设计事实 | 唯一维护位置 |
|---|---|
| 模块存在与职责 | [Module Architecture](../05-System-Architecture/04-Module-Architecture.md) |
| 领域字段与身份 | [Data Structures](../07-Data-Structures/00-README.md) |
| 共识安全规则 | [Raft Protocol](../../docs/09-Raft-Protocol.md)、[Correctness](../../docs/10-Correctness.md) |
| Agent 数量、队列容量、等待与拒绝策略 | [Thread Model](../08-thread-model/00-README.md) |
| Java 包、具体核心类型、关键签名、实现算法 | **本目录** |
| 端到端流程 | [Flows](../flows/00-README.md)；本目录只给方法级调用追踪 |

现有文件中标为 conceptual/illustrative 的方法由本目录给出精确落点；已发现的实质冲突及同步修改见 [24](24-Design-Decisions-Source-Alignment.md)。新增工程选择明确标记为 **LLD 决策**，不冒充原文已经定义的事实。

## 2. 阅读目录

| 编号 | 文档 | 编码时解决的问题 |
|---:|---|---|
| 01 | [模块与包](01-Module-Package-Map.md) | 在哪个 Gradle 模块、哪个包建类 |
| 02 | [核心类型目录](02-Type-Catalog.md) | 类型职责、可见性、所有者、实现依据 |
| 03 | [公共 API](03-Public-API.md) | Command、Query、结果、幂等和业务 SPI |
| 04 | [Core 接口边界](04-Core-Interfaces.md) | 纯共识决策怎样与 Runtime 协作 |
| 05 | [选举算法](05-Election-Algorithm.md) | Term/Vote 持久化与失败重试 |
| 06 | [复制与提交算法](06-Replication-Commit-Algorithm.md) | 流水线、冲突、持久化、Commit |
| 07 | [成员变更与切主](07-Membership-Transfer-Algorithm.md) | Stable/Joint、版本检查、TimeoutNow |
| 08 | [批量 ReadIndex](08-ReadIndex-Batching.md) | 新鲜屏障、异步 Apply 等待与取消 |
| 09 | [Runtime 与 Agent](09-Runtime-Agent-Design.md) | doWork、分片所有权与故障隔离 |
| 10 | [队列与内存交接](10-Queue-Buffer-Ownership.md) | Credit、异步完成、Buffer 释放 |
| 11 | [业务状态执行](11-State-Apply-Query.md) | Apply、查询、Runtime 输出、幂等、异常 |
| 12 | [WAL 与存储](12-Storage-WAL.md) | 写入顺序、force、恢复证据 |
| 13 | [快照与安装](13-Snapshot-Install.md) | 一致捕获、发布、安装 fencing |
| 14 | [恢复与关闭](14-Recovery-Shutdown.md) | 启动恢复、就绪、排空和终止 |
| 15 | [Client SDK](15-Client-SDK.md) | open/connect、路由、重试、结果线程 |
| 16 | [Aeron Transport](16-Transport-Aeron.md) | offer/tryClaim、收包、鉴权入口 |
| 17 | [Codec 与压缩](17-Codec-Compression.md) | 逻辑与物理表示、版本和边界验证 |
| 18 | [事件与 Sink](18-Event-Sink-Replay.md) | 可恢复事件源、投递、Cursor 与重放 |
| 19 | [控制面](19-Control-Plane.md) | REST、操作状态、授权与对账式确认 |
| 20 | [可观测性](20-Observability.md) | 指标记录、快照、导出与诊断 |
| 21 | [配置与装配](21-Configuration-Assembly.md) | 启动装配、资源表、配置校验 |
| 22 | [代码级链路](22-End-to-End-Code-Trace.md) | 从 public API 到方法调用的完整路径 |
| 23 | [实施顺序与测试](23-Implementation-Order-Tests.md) | 按依赖施工及逐算法断言 |
| 24 | [本轮决策与原文对齐](24-Design-Decisions-Source-Alignment.md) | 原文缺口、新增决策、保留边界 |
| 25 | [交付校验](25-Validation-Report.md) | 真正运行过的检查及未验证项 |
| 26 | [新增逻辑类型](26-Supporting-Types.md) | 本轮新增消息、结果、内部状态的字段 |
| 27 | [Snapshot API 增量复审入口](27-Revision-Review.md) | 当前接口、元数据边界、迁移表与实施前待验证项 |

## 3. 采用范围

**LLD 决策：**Java 21，根包 `com.smartscity.hyperraft`。这不是从压缩包中的 build 文件验证出的版本：基线只含 Markdown；实施时应与真实仓库构建配置对齐，不升级第三方库来“适配文档”。

核心算法、消息与资源设计属于本次详细设计。生产 Control Plane、自动 Snapshot/WAL GC、DSL、Lease Read、Follower Linearizable Read 仍按 PRD/阶段计划的边界处理；本目录定义扩展边界，不将它们伪装成首版已完成能力。

既有字段文档仍是字段唯一来源；[26](26-Supporting-Types.md) 只定义此前缺失的实现支撑类型。Java `record` 用于不可变配置、冷路径结果；热路径的可重用 view/decision 不逐消息分配 record。
