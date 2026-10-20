# S1/S2 实施交接与验证记录

2026-10-20：用户回复“认可”，批准上一轮明确提出的范围：认可当前 S1/S2 详细设计，完成一致性复审后，依次开发、验收并本地提交。
基线为 `facdb7a`。本记录更新批准状态，不把设计认可当成实现或测试通过。

## 有效范围

| 批次 | 批准的 owning 契约 | 实施 / 验收状态 |
| --- | --- | --- |
| S1 状态展示 | [Control 16](16-Replica-State-API.md)、[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)的本地角色部分、[S1 wire](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)的状态部分 | IMPLEMENTED / 验证通过（下述范围） |
| S1 主动切主 | [Control 17](17-Leadership-Transfer-Operations.md)、[Runtime 07](../08-Runtime/07-Leadership-Transfer-Recovery.md)、S1 wire | NOT_STARTED / NOT_RUN |
| S2 Rebalance | [Control 18](18-Rebalance-Preview-Execution-Review.md)、[19](19-Rebalance-Plan-API.md)、[20](20-Rebalance-Plan-Persistence.md)、[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)、[S2 wire](../06-Transport/06-S2-Governed-Admin-Wire.md)、[hosting v2](../05-Storage/06-Replica-Hosting-Catalog.md) | NOT_STARTED / NOT_RUN |

上述范围的历史 `IN_REVIEW`/“尚未授权实现”说明由本次批准替代；原始设计、讨论和历史测试状态保留，不能据此批准其他 R3 能力。
新 Group 创建、多 AZ/容灾、审批流、Control HA 不在施工范围。无外部 etcd。Benchmark NOT_RUN；Architecture Freeze、push/tag/release 均未授权。

## 开工一致性复审

- 角色为有效 Membership 与选举 owner 的只读投影；Candidate 必须有持久化自投票依据。采样不改变投票或业务准入。
- S1/S2 都先持久登记 SEND_INTENT 才能发送；历史未知与旧请求是否失效分别记录。有界请求退出不能通过 finally 释放未决治理限制。
- S2 父占用先于 S1 子登记，S1 子证据先于父推进；启动恢复两份未决记录的并集。它们共享一个 Group 治理互斥域，不能互相争抢独立锁。
- S1 保留一次选举触发；S2 保留计划的 0/1 次普通切主许可。S2 不自动调用人工任期恢复。
- Admin v6 是 S1 实施阶段版本，v7 在其上增加 S2；旧不带凭据的治理入口按已批准升级契约拒绝。普通读接口保留原义。
- S2 hosting v2 是独立本地格式升级；不扩展 Raft CONFIGURATION 日志、业务 Snapshot 或 ElectionMetadata 来追踪管理操作。
- 多 AZ、目录及跨 Cluster 的未决项不会进入本次实现。正常 Raft 安全收尾不受 Control 重启或取消中断。

## 对象、模式与线程

| 问题 | 采用 / 复用的模式与 owner | 边界 |
| --- | --- | --- |
| 统一状态和来源依据 | Value Object、只读投影；Runtime 采样，Control 合并，MGT 呈现 | 无持久“总角色”，不合并 Membership/Election owner |
| 单次切主及步骤阶段 | State、Command；专属 intent/slot/gate | Runtime/Server/Coordinator 只编排，不积累步骤状态 |
| 持久意图、RPC | Adapter；既有 AtomicControlFile、Transport codec | Core 保持 JDK-only，磁盘 I/O 不进入协议热路径 |
| 版本和恢复证据 | Policy / Specification | 校验在真正受理 owner 执行；HTTP 布尔值不能解锁 |
| 组装 | 复用 Factory / Assembler | 共享现有受管执行器与有界邮箱，无 per-Group 线程 |

已评估 Strategy、Abstract Factory、Builder、Facade、Template Method、Chain of Responsibility、Decorator、Composite、Observer：复用既有装配/观察边界，按实际变化采用 Builder；本次不增加通用流程引擎、事件总线或空策略层。

## 验证原则与当前证据

验收依据 [13](13-Lifecycle-Acceptance.md) 的 R/P/O/U 对应项。模型和 codec 单测辅助验证边界，实际网络、磁盘、重启与浏览器行为须在对应真实边界运行。
每批记录实际命令、结果及覆盖限制，完成架构/模式复审后本地提交。下面是本批实际执行结果；不扩大为 S1 切主或 S2 验收通过。

## S1 状态展示交付 · 2026-10-21

- Runtime 新增 `ReplicaStateSampler` 与 State 的 `ApplyProgressPublication`，分别在已有串行 owner 上发布不可变值；消费端只加本地经过时间，不把旧值刷新成新样本。空闲 State 的有界采样复用 State stripe，最多一个待采样工作。
- `CANDIDATE` 只由正式 round 和已持久自投票派生；成员资格、选举 owner 和业务准入未合并。Lifecycle 与角色独立，缺移除历史时显示 UNKNOWN。
- Control 新增 `/groups/{g}/state` 与 `/capabilities`。权限先于缓存刷新；视图分页绑定 viewId，64-bit 版本/位置使用字符串；缺成员证据时数量为 null，失联保留已观测成员，其他 Group 的不支持节点不计入本 Group coverage。
- 追赶合并按来源 term/configuration 和最老样本年龄核对；缺固定 barrier 不报告 CAUGHT_UP。普通 ACK 尚无目标 incarnation，因此本批还需当前目标自身的 commit 边界确认，缺证据显示 UNKNOWN；applied 始终单列。
- MGT 保持现有 Apple 风格和中英文，单角色列、独立同步状态、展开资格/生命周期/配置/源任期/持久性/采样来源；Leader 无追赶需求显示“—”。生成脚本修正 nullable 类型保留，未把 null 转成 0。
- Admin v6 仅启用状态 kind 9/10 与 result 4/5；旧命令/结果仍用 v5。实际验收发现并修正了 Aeron 分流只识别最新版本导致旧 Observe 超时的问题，两端现在识别完整受支持版本集合。切主新能力明确 UNSUPPORTED，旧管理行为留待下一批受控切换。

### 实际验证

| 验证 | 实际结果 / 边界 |
| --- | --- |
| Java 21 `./gradlew clean build --console=plain` | PASS，11m14s；正常构建不包含 Benchmark。随后新增 HTTP 权限测试和冷启动 coverage 修正，按下行复验 |
| `:hyperraft-control-plane:test :hyperraft-integration-test:operationsAcceptance -PmgtNode=…/node` | 最终修正后 PASS，34s；82 个 Control 测试，另一个显式真实运维验收用例通过 |
| 当前完整 `test` JUnit 报告 | 490 tests / 161 integration / 0 failed / 0 skipped；含全仓 clean build 与上述 Control 复验，显式 operationsAcceptance 另计 1 项 |
| 当前既有门禁 | ACTIVE_GATE + ARCHITECTURE_GATE 共 153/153 PASS，MISSING_TEST=0；报告见 `docs/testing/gate-results.md`。既有门禁不代表新增 S1/S2 全部场景已验收 |
| `ReplicaStateProcessAcceptanceTest` | 4 个独立 JVM、真实 Aeron UDP 和各节点磁盘；3 Voter + 1 Learner、写入后的 apply、kill/restart Learner、incarnation 改变、原磁盘数据继续应用；进程均清理。它验证状态观察/重启，不作为完整业务端到端交付的替代 |
| MGT `openapi / typecheck / test / build` | PASS，9 tests；lint/format PASS，既有 locale.test 的无用 fragment 仅为 info |
| 最终页面人工浏览器验收 | 真实 MGT proxy → TLS Control → Aeron 六节点两 Group；中英文单角色、Learner 无投票/竞选资格、各来源进度及年龄、过期 UNKNOWN 后刷新恢复、Leader 无追赶“—”通过。实际查看桌面与窄视口布局 |
| 协议/边界回归 | v5/v6 round-trip、实际旧读兼容、大于 JS 安全整数、缺字段/数字 long/重复 JSON/损坏/尾随数据、配置摘要方向和 ABA、PreVote/持久自投票、混合任期/过期 apply、viewId、权限先于采样、未知成员保留 |

### 架构与模式复审

PASS（人工源码复审）：新状态分别归 Replica/State 采样 owner；Control 的缓存与合并无治理权限。Runtime/Server/API 只新增装配/转发，未将状态机堆入通用 Coordinator。Core 摘要和持久性值保持 JDK-only；Transport 的有界 JSON adapter 使用既有 Jackson 版本，模块图已对齐。无新线程/线程池、per-Group worker、无界队列或持久格式。
采用不可变 Value Object、只读 Projection、Adapter，复用 Factory/Assembler 与既有有界调度。展示的纯派生分支不引入可变总角色或通用 State 引擎；未为只读接口添加 Strategy/Facade 空层。采样失败保留原值原年龄，不改变 Raft 结果。

### 仍未完成及限制

S1 单次切主/恢复和 S2 计划执行尚未实现，本批不得开启对应 capabilities 或修改其验收状态。快照安装阶段只来自真实 Runtime 会话；短暂 Candidate/安装阶段可能跨过五秒 UI 采样，不承诺捕捉每次瞬态。跨机器并非原子快照；当前 CAUGHT_UP 采用上述保守确认。旧 Server 混跑的完整二进制升级/治理隔离验收属于切主批次，不能用本批 v5 普通读兼容测试代替。
Benchmark NOT_RUN；Architecture Freeze 未执行；未 push/tag/release。
