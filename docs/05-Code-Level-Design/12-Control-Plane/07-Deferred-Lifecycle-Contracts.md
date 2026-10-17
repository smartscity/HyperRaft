# Group lifecycle design review

Status: **NEEDS_REVIEW — design only, 2026-10-18**. Baseline: `677a4b3`.

用户授权设计两项能力：创建新 Group、跨 Cluster 迁移与路由切换。
本组文档给出推荐方案，尚未获得设计批准或实现授权。
Control 多实例高可用暂缓，继续保留单实例部署边界；这里的“冻结第三项”
不是项目 Architecture Freeze。服务发布继续手动，Benchmark 不运行。

## 推荐决策

| ID | 推荐方案 | 代价与边界 |
| --- | --- | --- |
| LC-01 | 一个部署域使用一个外部 etcd 权威 Group 目录；事务预留 ID、记录生命周期和当前归属 | 新增外部基础设施依赖；不自建元数据 Raft，也不实现 Control 主备 |
| LC-02 | GroupId 保持现有 String 语义，调用者明确提供；全域原子预留、永不复用 | 不引入全局递增号、时间戳号或把 UUID 当唯一性证明；未完成创建也占用该 ID |
| LC-03 | 创建采用“预留 → 全部准备 → 授权启动 → Raft 验证 → 发布路由” | 复用现有三 Voter、两 Learner 规划；首版五个目标 Node 均需准备成功 |
| LC-04 | 跨 Cluster 采用有停写窗口的状态迁移，源端永久封存后才启动目标代际 | 不承诺无停机；源端任一未完成隔离的授权宿主不可达时不能切换 |
| LC-05 | 每次迁移分配新的 ownership generation；请求、持久化和路由均携带代际 | 是明确的新协议/持久化能力；旧客户端不能访问受管 Group，不能默认为 generation 0 |
| LC-06 | 目标建立新的 Raft 实例代际，导入业务快照；不复制源端投票和成员状态 | 跨代际 index/term 不可直接比较；历史位置必须连同 generation 展示 |
| LC-07 | 首版只对本设计创建的受管 Group 开放迁移 | 既有 Legacy Group 的在线接管不包含在本轮；不能仅登记一条目录记录便获得迁移资格 |

## 单一事实来源

| 设计事实 | 所属文档 |
| --- | --- |
| 权威目录、ID、版本、CAS、恢复、公共边界和资源上限 | [08-Group-Catalog.md](08-Group-Catalog.md) |
| 初次创建、不可变 manifest、Node 启动栅栏、创建成功条件 | [09-Group-Bootstrap.md](09-Group-Bootstrap.md) |
| 跨 Cluster 隔离、快照转移、切换、Client 路由及恢复 | [10-Cross-Cluster-Migration.md](10-Cross-Cluster-Migration.md) |
| 模块归属和新增依赖提案 | [Control 模块架构](../../04-Module-Architecture/12-Control-Plane.md)、[Package Map](../../04-Module-Architecture/13-Package-Map.md) |
| 当前已经实现的能力 | [Management MVP](04-Management-MVP.md)、[Admin API](05-Admin-API.md) |

本组提案不覆盖现行权威文档。若批准实现，先按下面的影响清单更新各 owning
文档，再进入编码；不能拿本提案中的类型名当作已存在的 Java API。

## 与当前设计的差异

| 当前约束 | 提案中的明确变更 | 实现前必须对齐的 owner |
| --- | --- | --- |
| Control 目录是有界本地诊断/幂等回执，非全局事实 | 外部目录拥有 ID 与归属决策，本地操作记录仍只是诊断 | Control、配置 |
| 完整排序 Group 集合计算初始目标 Cluster | 创建时在固定目录 revision 的完整集合上计算一次，并永久记录选择；不能重算活跃 Group 归属 | [Group Placement](../../03-Configuration/04-Group-Placement.md) |
| Header 只有 requestId/clusterId/groupId | 受管协议增加独立的 authority/generation 围栏字段；具体新帧布局在实现阶段先更新协议 owner | [Core Protocol](../02-Core/09-Protocol.md)、Transport |
| Node hosting v1、Snapshot v1、现有恢复记录 | 新增受管代际、启动/封存栅栏和迁移 genesis 格式，旧格式不做原地语义复用 | Storage、Runtime recovery |
| Client 绑定单 Cluster | 受管路由在目录允许的多个 Cluster 间选择，保留现有有限重试与 UNKNOWN_OUTCOME | Client |
| 一个活跃 Group 的所有成员在同一 Cluster | 保持：目标准备区不能投票；目标启动前源端共识实例已停止并被永久围栏隔离 | Server、Runtime |

## 对象与模式评审

| 问题 | Pattern Candidates | 决定与理由 |
| --- | --- | --- |
| 创建、迁移和 Node 代际状态有多阶段及非法转换 | State、Command | 采用：BootstrapOperation、MigrationOperation、ReplicaGenerationGate 分别拥有自己的转换；不向 ControlOperation/ReplicaRuntime 堆阶段字段 |
| etcd、快照字节流、现有 Admin RPC | Adapter | 采用：基础设施通过端口适配，不进入 Core/Consensus；不让 Control 直接读 Server 文件 |
| 标识、manifest、路由和快照来源必须一致 | Value Object、Specification/Policy | 采用：不可变值以及唯一的验证规则，避免散落的 primitive 比较 |
| 复杂启动与导入装配 | Factory、Builder | 复用既有装配方式，新增 Bootstrap/Import 的具体装配入口；不创建全能 Context |
| 目录 CAS 和阶段执行共同维护幂等 | Domain collection、Facade | 目录集中维护不变量；HTTP 只做权限、映射和 Operation 返回 |
| 布局算法 | Strategy | 复用已有 PlacementPlanner；不新增“强制迁移”策略绕过安全条件 |
| 多种流程都可抽象为工作流引擎 | Template Method、Abstract Factory | 本轮拒绝通用引擎：两套流程的取消和不可逆点不同，类型明确的命令已足够 |
| 权限检查、审计、层级生命周期 | Chain of Responsibility、Decorator、Composite、Observer | 复用现有授权、审计和资源关闭边界；无独立变化需求，不增设链、事件总线或层级框架 |

设计复审结果：Core 保持基础设施无关；Discovery Registry 继续只拥有拓扑；
Control 不拥有业务状态或 Raft Membership；业务 apply 不接收路由、回调或网络上下文。
新增状态由独立对象拥有。本次未修改 Java 类，没有增加 mutable fields、分支或线程。
目录不是跨系统原子事务：正确性依赖持久栅栏与单向状态转换，失败时允许停服。

## 实施顺序与完成条件

| 阶段 | 范围 | 完成门禁 |
| --- | --- | --- |
| D0 | 用户审阅 LC-01～LC-07，确认依赖、停写及兼容边界 | 设计批准记录；当前为 NEEDS_REVIEW |
| D1 | 对齐 owning 文档、定义版本化 codec/persistence/错误契约，目录适配与代际围栏 | 所有协议读写端明确升级矩阵；目录冲突和持久化故障测试 |
| D2 | 新 Group 创建端到端 | B-01～B-08；五 Node 实际创建、选举、写读、重启与失败恢复 |
| D3 | 迁移封存、受限快照传输、导入和路由 | M-01～M-12；两个 Cluster 共十 Node 的真实故障验收 |
| D4 | Apple 风格 MGT/CLI 操作、诊断和运维手册 | 浏览器创建及迁移，状态/错误/不可取消边界与后端一致 |

D1 不得只交付骨架后宣称 D2/D3 完成。实现时必须保留现有回归门禁，
并新增本文引用的 correctness acceptance；不以 Benchmark 作为这些能力的验收。

## 本次设计交付证据

- 当前代码/现有 owning 文档核对：已完成；两项能力仍未实现。
- 架构和模式评审：已完成提案层面的职责、安全顺序、恢复与兼容性检查。
- 文档检查：50 个本地链接有效、Markdown fence 配对、26 个验收场景编号连续且唯一；
  diff 空白检查通过。检查只验证文档结构，不验证协议实现。
- 新协议、持久化、真实集群、浏览器测试及 build：NOT RUN（仅文档设计）。
- Benchmark：NOT RUN。设计批准、实现授权、Architecture Freeze：均未发生。

主要待审风险是外部目录部署成本、封存后的停服时长、全宿主隔离要求、
应用快照可移植性，以及新代际的升级边界。未承诺灾难性数据丢失后的自动恢复。
