# 历史交付校验与当前修订验证

> 第 1–4 节是 **2026-09-30 原始 LLD 交付记录**；第 5 节是状态机合并之前的全量修订记录；第 6 节是 Snapshot API 增量修改之前的状态机合并记录。它们的数字和接口样例只适用于当时的版本。Snapshot API 增量版检查见第 7 节；当前 Runtime 输出修订检查见第 8 节。

## 1. 基线与检查对象

基线文件：`Archive(20260930-161430).zip`。SHA-256：`d81f134b0ac6653e7d664182870c53514d6b6975ab287e717315fcb616e6ca03`。

检查对象为本次新增的 `14-Code-Level-Design/` 及必要修正的既有 Markdown。基线只有文档，本轮不提交生产 Java，不重写 AGENTS.md，不创建新的生产 Gradle 模块。

## 2. 已实际执行

| 检查 | 实际结果 | 解释 |
|---|---|---|
| 新增与修改文件的相对链接 | **504/504 通过** | 在“原文 + 补丁”完整路径集合验证，不要求ZIP包含未修改来源 |
| Mermaid parse + SVG render | **13/13 通过** | 使用本地已安装 Mermaid 与 headless Chromium；不是仅数 begin/end |
| 原图解析修复 | 2处 | Write Flow/Write Sequence 消息中的分号导致断句，已修改并重新渲染 |
| 设计模块依赖图 | **10个模块，无循环** | 检查设计声明的边；不是扫描尚不存在的生产class文件 |
| Java签名类型落点 | **251个核心/支撑类型有唯一目录落点；签名未解析类型0** | 扣除JDK类型、泛型形参及明确标注的两个业务例子；不等同javac编译通过 |
| Commit边界示例模型 | **11232个小状态组合通过** | 检查单调性、durable与verified-prefix边界 |
| Joint quorum示例模型 | **16种ACK集合通过** | 三旧/三新voter替换一个成员的双多数派规则 |
| 连续Cursor示例模型 | **96次ACK到达状态通过** | 四事件的全排列，不跨越未确认缺口 |
| ZIP和文件差异 | 通过，见PATCH-README | 仅Markdown；没有未修改原文、系统隐藏文件、Java实现或字体资源 |

本地渲染后查看了依赖图和代码级时序图，未发现截断或重叠影响阅读的问题。Mermaid运行环境与项目编辑器版本可能不同；本报告证明在本次实际使用的本地渲染器中通过，不承诺所有历史版本兼容。

## 3. 未执行，也不作对应声明

没有执行Gradle编译、生产Java单元测试、JRaft对照性能测试、真实三节点Aeron集成、磁盘断电/文件系统崩溃测试、完整模型检验或长稳压测。上面的Python小状态模型只验证列出的数学规则，不证明完整Raft实现正确。

接口和算法已经写成施工输入；Java方法体、构建任务、golden bytes fixture和自动化测试仍由后续实现切片交付。新增初始容量参数没有性能实测背书。

## 4. 源码阶段的验证入口

按 [23](23-Implementation-Order-Tests.md) 的切片，先实现API/逻辑类型、编码向量和纯Core测试，再连接Storage与Runtime。其他暂不实现的生产能力范围在 [24](24-Design-Decisions-Source-Alignment.md) 明示，不允许用内存适配器或stub宣称已满足持久化/恢复保证。

## 5. 2026-10-01 上一版全量修订检查（历史）

本节只记录本次工作树实际执行的检查，与上面的历史报告分开。复审范围及迁移理由见 [27](27-Revision-Review.md)。

| 检查 | 实际结果 | 范围和限制 |
|---|---|---|
| PlantUML `-checkonly`、`-tsvg`、SVG XML 解析 | 通过 | [MVP0 源](../uml/12-MVP0-Core-Raft.puml)；生成 SVG 并用 `xmllint --noout` 检查。Quick Look 缩略图人工查看包/类全图，无明显截断；图很大，逐字复审请用源文件/评审树 |
| PUML → 评审树结构生成 | 99 类型、278 成员、51 关系 | 从 PUML 重新计算并生成 [评审树](../uml/12-MVP0-Core-Raft-Review-Tree.md)；这是结构一致性，不是 Java 类型检查 |
| Mermaid CLI 12.0.0 parse + SVG render | 44/44 通过 | 当前变更集中 34 个 Markdown 文件的 Mermaid；另将读、选举、控制面样本转 PNG 人工检查布局。解析/渲染不证明协议语义正确 |
| 相对 Markdown 链接与锚点 | 760 个内链、1 个锚点，缺失 0 | 扫描 docs；外部 URL 内容不在此计数 |
| 类型目录唯一性 | 276 行类型，重复名称 0 | 检查 [02](02-Type-Catalog.md) 的同名落点；不等同 javac 编译通过 |
| Java 21 `javac` 最小装配样例 | 通过 | 用临时桩类型编译 `旧 Group 注册回调`、StateFactory、StateMachine、ManagedState binder 的泛型形状；不是仓库生产源码编译，也未验证 codec 动态选型 |
| `git diff --check HEAD`、staged diff、变更文档空白 | 全部通过；115 个 `.md`/`.puml` 文件无行尾空白 | 使用 `core.quotePath=false` 处理中文文件名；包含当前工作树既有未提交设计内容，未修改用户的 Archive.zip |
| 旧名/旧签名扫描 | 仅迁移表/决策记录中保留旧类型名；活动接口没有旧签名 | 扫描 `docs` 的 Markdown/PUML；方法名中的 Request/Response 表示处理动作，不是旧类型定义 |

仓库目前没有生产 Java 源码、Gradle 测试或基准可运行。因此没有执行 Java 编译、单元/故障/三节点测试、Aeron 互操作、golden bytes 或性能基准；[23](23-Implementation-Order-Tests.md) 中的场景是未来实施的验收要求，不是通过记录。

## 6. 2026-10-01 StateMachine 合并版检查（历史）

复审入口：[27](27-Revision-Review.md)。以下均针对当前工作树实际执行；第 5 节旧接口的临时编译样例不用于证明本版。

| 检查 | 实际结果 | 边界 |
|---|---|---|
| PlantUML 1.2026.8 `-checkonly`、`-tsvg`、`xmllint --noout` | 通过 | [MVP0 PUML](../uml/12-MVP0-Core-Raft.puml) 语法及生成 SVG XML 有效；不证明图内协议安全 |
| PUML → 评审树生成 | 99 类型、280 成员、50 关系 | [可编辑树](../uml/12-MVP0-Core-Raft-Review-Tree.md) 从 PUML 重新生成；不是 Java 编译 |
| Mermaid CLI 12.0.0 parse + SVG render | 64/64，通过；覆盖 docs 下 46 个 Markdown 文件 | 包括当前状态机读写、恢复、快照和关闭流程；只验证语法/渲染 |
| 相对 Markdown 链接 | 771 个内链，缺失 0 | 扫描 docs；外部 URL 未验证；本版无锚点链接 |
| 类型目录唯一性 | 274 行类型，重复名称 0 | 仅 [类型目录](02-Type-Catalog.md) 的同名检查 |
| Java 21 `javac` + `java` 临时桩 | 通过 | 编译并运行 `StateMachine extends AutoCloseable`、`GroupRegistration(Supplier<? extends StateMachine>, ApplicationCodec<?>)`、无事件构造引用及旧发布门面装配回调；断言两个 Supplier 调用返回独立状态机。不是生产源码或实现生命周期测试 |
| 旧接口与签名扫描 | 活动文档中 0 处 | `StateFactory`、`ManagedState`、公共 `S`、state 参数已从活动定义和图中清除；第 5 节历史样例保留原文并标为历史 |
| `git diff --check HEAD` | 通过 | 含已有未提交工作树内容；未暂存、提交或修改用户 Archive.zip |

仓库仍无生产 Java 源码、构建任务或基准；未运行三节点一致性、故障恢复、快照编码互操作、事件重放、ReadIndex、性能或生产测试。临时桩只证明类型形状和独立实例示例可编译，不能证明实际业务状态机遵守生命周期与确定性约束。

## 7. 2026-10-01 Snapshot API 增量版检查

复审入口：[27](27-Revision-Review.md)。以下结果只用于本次快照 API 修订；上节历史签名和计数不是当前契约。

| 检查 | 实际结果 | 边界 |
|---|---|---|
| PlantUML 1.2026.8 `-checkonly`、`-tsvg`、SVG XML 解析 | 通过 | [MVP0 PUML](../uml/12-MVP0-Core-Raft.puml) 可解析并生成有效 SVG，不证明协议安全 |
| PUML → 评审树重新生成 | 97 类型、284 成员、50 关系 | [评审树](../uml/12-MVP0-Core-Raft-Review-Tree.md) 与当前 PUML 结构对应 |
| Mermaid CLI 12.0.0 parse + SVG render | 67/67 通过，覆盖 48 个 Markdown 文件 | 包含 Snapshot/Recovery 时序与跨组件图；语法/渲染不证明算法正确 |
| 相对 Markdown 链接 | 785 个内链、0 个锚点，缺失 0 | 扫描 docs，外部 URL 不在范围内 |
| 类型目录唯一性 | 271 行类型，重复名称 0 | 仅 [类型目录](02-Type-Catalog.md) 同名检查 |
| Java 21 `javac` + `java` 临时桩 | 通过 | 编译并运行 `Snapshot capture()`、`restore(Snapshot)`、业务 Snapshot 关闭与独立 Runtime metadata 的最小形状；不是生产源码或真正 Codec/恢复测试 |
| 旧公共快照类型/签名扫描 | 0 处 | 全仓文本扫描已删除的捕获对象、位置值和业务 API 读写器及其旧方法签名；未扫描二进制 Archive.zip |
| `git diff --check HEAD` | 通过 | 包括先前用户未提交改动，本轮未暂存或提交 |

仓库没有生产 Java 源码、构建任务或基准；本轮未运行实际快照编码互操作、故障恢复、三节点 Raft 或性能测试。业务 Snapshot 具体类型的 Codec/profile 绑定与 golden bytes 仍需在实施前冻结；缺失或不兼容时恢复必须 fail closed。

## 8. 2026-10-01 Runtime 输出增量版检查

复审入口：[27](27-Revision-Review.md)。本轮只修订业务发布接口与 Runtime 输出/Sink 订阅；第 1–7 节均为历史检查，不能证明当前 API。

| 检查 | 实际结果 | 边界 |
|---|---|---|
| 已撤销发布类型/调用扫描 | 当前可编辑文档与 PUML 中 0 处 | 扫描业务发布门面、发布器、旧业务事件标记、映射回调及发布调用；未改用户的二进制 Archive.zip |
| Mermaid CLI 12.0.0 parse + SVG render | 68/68 通过；更新后的 Publish/Sink 嵌套筛选时序单独重渲染通过 | 覆盖 docs 中所有 Mermaid 图；只证明语法与本地渲染器可渲染 |
| PlantUML 1.2026.8 `-checkonly` | 通过 | MVP0 活跃图不含 Sink；不证明 Java 或协议正确 |
| Java 21 `javac` 最小接口桩 | 通过 | 临时编译 `StateMachine`、`GroupRegistration`、只读 `EventEnvelope(commandType, Command<?>)`、`EventSink.commandTypes/deliver` 及 MatchSink 类型声明；不是生产源码测试 |
| 相对 Markdown 链接 | 831 个内链，缺失 0 | 扫描 docs（包含本轮文件清单中的 URL 编码路径）；外部 URL 未验证 |
| 类型目录唯一性 | 268 行类型，重复名称 0 | 仅 [类型目录](02-Type-Catalog.md)；不等同生产编译 |
| 本轮 49 文件的 `git diff --check HEAD -- <paths>` 与行尾空白扫描 | 通过 | 全仓 diff 另含非本轮 `(done)02-HyperRaft-Detailed-Domain-Model.md:271` 的 Markdown 双空格硬换行；本轮未暂存/提交 |

仓库仍无生产 Java 源码或可运行的 Sink 测试，因此未执行实际重放、故障注入、Kafka/Matching 集成或性能基准。`void apply` 的正常返回只提供“Apply 已完成”；设计不能据此输出业务接受/拒绝结果，也不能把 MatchSink 收到 `PLACE_ORDER` 当作订单已被业务接受。若该业务语义必需，先冻结可观察的确定性输入/API 契约，再实施 Sink 映射。
