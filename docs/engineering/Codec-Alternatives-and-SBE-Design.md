# HyperRaft 双 Codec 设计与 SBE 选型依据

日期：2026-10-17。状态：业务 Codec 双实现及配置选择已接入，性能选型待测量。范围：保留现有默认业务 Codec，增加可选的 SBE Codec；Aeron 和现有 RPC 流程保持不变。实现契约见 [SBE 应用编码](../05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md)，部署入口见 [Codec 配置](../03-Configuration/12-Application-Codec.md)。Benchmark 尚未运行，也不在当前任务中运行。

## 当前判断与引入动机

HyperRaft 值得保留现有编码，同时引入一个可以公平比较的 SBE 实现。目的在于验证：在保持业务 API、Raft 语义和持久化保证的前提下，显式 schema 和生成代码是否能够减少业务编解码的 CPU、内存分配和延迟，以及这些收益能否覆盖维护成本。

**当前倾向是保留现有 Codec 作为默认接入方式，将 SBE 作为稳定、高频、性能敏感业务的可选方案。** 对具体性能热点，值得优先验证 SBE；对所有业务统一切换默认编码，目前缺少依据。后续实测可以改变这个判断，包括发现 SBE 收益有限，或发现收益足够大、接入工具足够完善，从而扩大采用范围。

这个倾向有两方面原因。现有默认 Codec 让支持范围内的 Java record 可以直接参与通信，业务接入成本较低。SBE 将数据布局提前确定并生成访问代码，具备优化当前反射和中间对象开销的条件，但业务 schema、类型映射和版本演进需要额外维护。性能潜力与易用性是需要同时衡量的目标。

需要通过双实现回答三个问题：

- 相同业务消息下，SBE 是否实质减少编解码耗时、分配和消息大小？
- 放入真实 HyperRaft 读写链路后，这些变化能否改善尾延迟、可持续吞吐或资源成本？
- 接入与演进成本是否值得，哪些业务适合选择它？

## Aeron 与 Codec 的边界

Aeron 负责传输字节，SBE 负责消息的二进制表达。SBE 官方说明其 Java 和 C++ 实现可以与 Aeron 配合使用。[SBE 官方介绍](https://github.com/aeron-io/simple-binary-encoding)

本次考虑的是业务 payload 编码的双实现：

```mermaid
flowchart LR
    A[同一组业务 Command Query Result] --> B[现有业务 Codec]
    A --> C[SBE 业务适配器]
    D[业务 schema] --> E[构建期代码生成]
    E --> C
    B --> F[编码后的 payload]
    C --> F
    F --> G[现有 RPC 封装]
    G --> H[Aeron]
```

图中的两条编码路径在装配时择一使用，不表示一次请求编码两遍。接收端使用对应解码器，还原相同的业务对象和含义。

当前实现和后续实验要区分三个层次：

| 层次 | 当前归属 | 本次设计中的处理 |
| --- | --- | --- |
| 网络通信 | Aeron 适配器 | 固定使用 Aeron |
| Peer 与 RPC 外层封装 | `PeerProtocolCodec`、`WriteRpcCodec`、`QueryRpcCodec` 等 | 第一轮保持现状；若以后比较外层 SBE，另设实验 |
| 业务 Command、Query 与返回值 | `CommandCodec`、`QueryCodec` 及默认实现 | 首轮双实现的比较对象 |

现有 Peer transport SPI 选择物理传输实现，不承担业务编码选择。模块边界以 [Transport 模块设计](../04-Module-Architecture/06-Transport.md)、[Package Map](../04-Module-Architecture/13-Package-Map.md) 为准；当前 Codec 契约以 [RPC 与 Codec 设计](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) 为准。本篇记录选型理由与候选设计，不改写这些 owning 文档的现有 API 或协议版本。

## 现有 Codec 如何适应业务

当前默认业务编码并不是 JSON，也不是 Java 原生对象序列化。它使用自定义的、有版本与大小限制的二进制格式。

[DefaultCommandCodec](../../hyperraft-transport/src/main/java/io/hyperraft/transport/codec/DefaultCommandCodec.java) 和 [DefaultQueryCodec](../../hyperraft-transport/src/main/java/io/hyperraft/transport/codec/DefaultQueryCodec.java) 会记录业务类型名，并委托 record 编码器处理字段。[RecordPayloadCodec](../../hyperraft-transport/src/main/java/io/hyperraft/transport/codec/record/RecordPayloadCodec.java) 缓存每个类的结构；[RecordSchema](../../hyperraft-transport/src/main/java/io/hyperraft/transport/codec/record/RecordSchema.java) 在处理消息时仍调用反射访问器，并在解码时构造业务对象。

因此，“现有方式更贴近业务变化”在**开发接入便利性**上成立：业务新增一个满足约束的 record，通常无需另写描述文件或改框架核心。它并不意味着可以处理任意 Java 对象。[RecordEncoding](../../hyperraft-transport/src/main/java/io/hyperraft/transport/codec/record/RecordEncoding.java) 明确限定支持类型，而且 Command 与 Query／Result 的支持范围并不完全相同。

在**跨版本兼容性**上，不能把这种便利理解为自动适应。当前字段按 record 声明顺序读写，整体格式版本也不能代替每种业务消息的演进规则。修改字段数量、类型、顺序或 Java 类名，可能导致旧消息读取失败；交换同类型字段还可能使字节能读出来而含义发生变化。变更上线和旧日志恢复仍需专门验证。

## SBE 是否会把业务写死

SBE schema 是消息的数据结构契约，通常以 XML 表达，描述消息类型、字段、数值类型、变长数据和版本。构建工具依据 schema 生成编解码代码。它固定的是某个版本的字节布局，不是业务逻辑，也不要求业务永远不能变化。[SBE 入门示例](https://aeron.io/docs/simple-binary-encoding/basic-sample/)

生成的 Java 访问器可以直接读写 buffer，固定字段有确定布局，重复组和变长字段需要按规定顺序访问。这种使用方式适合提前明确消息结构。[SBE Java 使用指南](https://github.com/aeron-io/simple-binary-encoding/wiki/Java-Users-Guide)

业务变化后是否需要修改 schema，取决于变化是否影响消息契约：

| 业务变化 | 现有默认 Codec | 业务字段采用 SBE 时 |
| --- | --- | --- |
| 调整业务算法，输入输出结构与含义不变 | 通常不用改 Codec | 通常不用改 schema |
| 同一个订单的价格或数量换了一个值 | 正常编码新值 | 正常编码新值，无需生成新代码 |
| 给订单消息增加一个字段 | 修改 record，并解决旧数据兼容 | 修改 schema 和业务映射，重新生成，并验证兼容 |
| 新增一种 Command 或返回类型 | 在支持类型范围内可接入，接收端需有对应类 | 增加对应消息定义和类型映射，再生成代码 |
| 把金额单位从分改成元 | 字节可能仍可读，但业务语义已变 | 相同整数布局也不能保证语义兼容；两边均需明确版本策略 |
| 更改已有字段类型或删除字段 | 可能破坏旧数据读取 | 需要兼容迁移，必要时使用新消息模板 |

例如，业务原来有以下简化命令，`PlaceOrder` 和 `OrderResult` 都属于应用：

```java
record PlaceOrder(long priceTicks, long quantity) implements Command<OrderResult> {}
```

采用 SBE 时，应用 schema 为这两个字段定义确定的布局，应用适配器在 `PlaceOrder` 与生成的访问器之间映射。增加 `clientOrderId` 后，显式 schema 方案需要同步更新 schema、生成代码和映射；框架核心仍不需要知道订单字段。生成代码由工具重建，不应手工修改。

SBE 支持受规则约束的演进，例如在固定字段块末尾增加可选字段，更新版本并声明 `sinceVersion`。旧消息没有的新字段需要明确缺省含义；修改或移除已有字段不能假设仍然兼容。具体规则见 [SBE 消息版本演进](https://github.com/aeron-io/simple-binary-encoding/wiki/Message-Versioning)。对 Raft 命令，还必须证明缺省含义不会使新旧副本产生不同业务状态。

## 哪些描述文件由框架决定

**字段属于谁，字段的 schema 就应由谁维护。** 框架能够确定公共消息结构，但无法预先决定所有应用的订单、账户或风控模型。

| 内容 | 维护者 | 框架能否统一确定 |
| --- | --- | --- |
| 请求关联、公共状态和 RPC 封装 | HyperRaft 对应协议 owner | 可以，随框架协议演进 |
| Raft 协议消息字段 | 对应 Consensus／Replication 等 owner | 可以，需遵守模块依赖与协议契约 |
| 订单、账户等 Command／Query／Result 字段 | 应用或其共享协议包 | 应由业务决定 |
| schema 生成任务、适配约束和有界资源机制 | 框架工具或应用构建工具 | 框架可以提供通用能力 |
| 字段业务含义、稳定类型标识和升级兼容 | 相应消息 owner | 工具可以检查，不能替业务决定 |

“框架把 SBE 描述文件定好，以后业务无需维护它”有两种不同含义：

**只用 SBE 编码框架外层，业务内容保留为不透明 payload。** 这种方式可以由框架统一维护 schema。业务继续用现有 Codec 生成 `byte[]`，SBE 只知道这段数据的长度和字节，不知道里面的订单字段。因此，它不能消除业务 payload 内部原有的反射和对象构造开销，也不属于本次业务双 Codec 比较。

**用 SBE 直接编码具体业务字段。** 这种方式需要与业务结构对应的 schema 和映射。框架提供扩展边界，应用维护自己的协议包，并让 Client、Server 和需要回放日志的副本加载兼容实现；应用无需修改 HyperRaft 核心仓库。框架内置的业务示例 schema 只能覆盖示例，不能代表用户业务。

也可以设计通用的“字段列表加类型标签”schema，让框架统一承载动态业务结构。但这相当于在 SBE 内再建立一套通用序列化协议；动态查找、标签处理和对象转换仍然存在。其性能应单独验证，不能用具体业务字段的 SBE 测试结果替它背书。当前不选择这条路线作为第一轮实验。

## 能否免去业务手写 XML

可以通过构建工具减少重复劳动，但这是额外工具能力，不是接入 SBE 后自动拥有的效果。

| 方案 | 业务需要维护什么 | 当前倾向 |
| --- | --- | --- |
| 现有 record Codec | Java 类型及兼容约定 | 保留为默认方式 |
| 显式业务 schema 加 SBE 适配器 | schema、Java 映射、版本历史 | 作为首轮 SBE 比较方案，变化与成本清晰 |
| Java 声明生成 schema 和适配代码 | Java 声明、稳定标识、演进元数据及兼容历史 | 收益成立后再评估工具投入 |

即使将来从 Java 自动生成 schema，也不能每次按反射顺序重新分配标识或重排已有布局。工具必须保留历史契约、发现不兼容修改，并为缺省值和类型语义提供明确规则。自动生成可以减少手写文件，无法消除 schema 的所有权和兼容责任。

## 现有编码与 SBE 的具体取舍

| 维度 | 现有默认业务 Codec | 显式业务 schema 的 SBE Codec |
| --- | --- | --- |
| 接入速度 | 支持范围内的 record 接入简便 | 需要 schema、生成任务和业务映射 |
| 布局决定时间 | 根据 Java record 结构建立运行期缓存 | 在构建期确定并生成代码 |
| 热路径访问 | 已缓存结构，仍有反射调用和对象构造 | 可用生成访问器替代反射；恢复业务对象仍有成本 |
| 类型身份 | 当前编码携带 Java 类型名 | 可以通过稳定 schema／template 标识映射业务类型 |
| 分配与复制 | 存在流、数组、反射参数及业务对象开销 | 有减少中间开销的空间；`byte[]` 契约及对象映射仍可能分配 |
| 消息大小 | 包含类型名和自定义字段表示 | 可能减少类型描述开销，但头部、字段宽度和填充也占空间；不保证总是更小 |
| 跨语言 | 当前默认格式与 Java 类模型绑定 | 同一 schema 可生成多语言代码，仍需统一业务语义 |
| 业务快速变化 | 开发步骤少；兼容问题需要另行处理 | 变更步骤较显式，便于协议审查，但维护成本更高 |
| 长期演进 | 当前没有通用的业务 schema 演进机制 | 有版本表达能力，需按规则设计与测试 |
| 调试与运维 | 主要追踪 Java 类型和当前编码逻辑 | 还需追踪生成器版本、schema 版本和部署的协议包 |
| 适用倾向 | 常规 Java 应用、接入便利性优先的场景 | 消息相对稳定、流量高、尾延迟或 CPU 成本敏感的场景 |

SBE 的性能设计包括直接访问 buffer、Flyweight 访问器和顺序读写，详见 [SBE 设计原则](https://github.com/aeron-io/simple-binary-encoding/wiki/Design-Principles)。以上“有优化空间”是基于代码结构的工程判断，不是 HyperRaft 的测量结果。

HyperRaft 当前业务 API 接收 Command／Query 对象并返回业务 R。SBE 适配器也应服务同一 API，不能把访问器暴露给 StateMachine 后，拿这个少做了对象转换的路径与现有完整路径直接比较。需要单独测访问器本身时，应明确标为生成代码的局部开销实验。

## 双实现的对象边界

第一轮沿用现有 `CommandCodec`、`QueryCodec`，保留现有默认实现。`io.hyperraft.transport.codec.sbe.SbeCodecs` 通过有界 Builder 组装应用映射，返回这两个既有接口；`SbeMessageCodec<T>` 连接业务类型和生成的 SBE 访问器。具体头布局、版本匹配与资源契约由 [SBE 应用编码](../05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md) 负责，未新增 Gradle 模块。

| 对象或边界 | 责任与资源归属 |
| --- | --- |
| 现有默认 Codec | 维持现有格式与行为，作为基线 |
| SBE 业务适配器 | 映射业务对象和生成访问器，实施大小、类型、版本校验 |
| 应用协议包 | 拥有业务 schema、稳定消息标识、生成代码和语义转换 |
| Client／Server 装配 | 启动时选择并注入兼容的 Codec，不在核心流程中反复判断编码模式 |
| 每次调用或明确执行所有者 | 拥有可变访问器和临时 buffer，明确复用、释放和容量边界 |
| StateMachine | 继续处理业务对象和确定性的业务状态转换 |

`CommandCodec` 同时负责 Command 和写入返回值。其结果方法当前带有默认的 record 编码实现；SBE 方案需要覆盖结果编解码，不能只替换请求后就把整条读写链路标成 SBE。`QueryCodec` 也应同时覆盖 Query 和返回值。

生成的 Flyweight 会记录 buffer、偏移和读取位置，不能让多个并发调用共享一个可变实例；变长数据的访问顺序也需要遵守约束。[SBE 安全使用指南](https://github.com/aeron-io/simple-binary-encoding/wiki/Safe-Flyweight-Usage) 对应的适配器必须满足现有 Codec 的并发、有界和非阻塞调用要求。第一轮返回的 `byte[]` 应可被异步下游独立持有；不能让后续编码覆盖仍在队列或日志流程中使用的内容。

模式选择为：用 **Strategy** 表达两种 Codec，用 **Adapter** 隔离 SBE 生成代码，用启动 **Factory** 根据配置选择，并由既有 **Assembler** 注入。`ServiceLoader` 发现业务 `SbeSchemaProvider`，有界 Builder 校验并冻结注册信息；保留显式装配作为扩展入口。这里没有运行中切换状态机的需求，因此不增加 State 模式、专属线程或每 Group 的 buffer 池。

## 切换编码与历史数据

两种 Codec 实现同一个 Java 接口，不代表它们的字节格式相互兼容。实验切换应在启动时进行，并让对应的 Client、Server 和副本使用匹配的业务契约。

这个问题也涉及持久化：[GroupWrites](../../hyperraft-server/src/main/java/io/hyperraft/server/write/GroupWrites.java) 将 Command payload 交给日志追加流程；[TypedStateMachineApplier](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/TypedStateMachineApplier.java) 在应用日志时调用所配置的 Codec 解码。因此，即使磁盘日志的外层结构不变，更换业务编码也改变了已存 payload 的解释方式。

首轮 A/B 性能实验建议使用独立的新数据目录，以相同业务操作建立相同初始逻辑状态。验证各自的重启恢复能力，但不把这种隔离实验当作现有集群迁移成功。

上线迁移前需要单独确定编码识别方式、旧日志解码保留期、恢复与回滚策略，以及混合版本节点的准入规则。不能通过“解码失败就换另一个 Codec 试试”来猜测格式。SBE 自身的版本字段用于其 schema 演进，不会自动识别或转换现有自定义编码。快照也需要检查应用自己的序列化约定，不能假设它一定随 Codec 改变或一定不受影响。

## 未来验证与 Benchmark 设计

正确性门禁先于性能实验。两套实现应还原相同业务含义，保持现有成功与失败语义、请求边界和 Raft 保证；不要求生成相同字节。

正确性覆盖至少包括正常往返、支持的 null 与边界值、编码大小限制、截断与非法输入、未知类型／版本、并发调用、buffer 复用隔离、写入结果类型、真实读写及重启回放。现有过载、超时和关闭路径应继续通过集成回归。新旧业务版本需要验证状态一致性，而不仅是“解码没有抛异常”。

性能测试分开回答两个问题：

| 层次 | 测量内容 | 指标 |
| --- | --- | --- |
| Codec 独立测试 | 完整业务对象到 `byte[]` 的编码，以及 `byte[]` 到业务对象的解码；分别覆盖 Command、Query、Result | 耗时、每次分配字节数、编码长度；冷启动与稳定运行分开 |
| HyperRaft 端到端测试 | 相同业务、Aeron、RPC、复制、持久化和结果返回条件下的真实操作 | 在既定延迟目标下的可持续吞吐，P50／P99，CPU、GC、失败率和背压 |

实验样本应覆盖小型数字消息、ASCII 与中文字符串、不同长度字节数组、较大返回值和支持范围内的嵌套结果。A/B 主比较使用两边都支持且都未超过限额的数据；单边支持的类型或仅在一边越界的样本另列为能力或边界差异，不混入吞吐汇总。

公平性要求如下：

- 现有实现保留其结构缓存并充分预热；两边都计入业务对象映射、校验和输出数组的实际成本。
- 固定业务操作序列、结果含义、消息分布、并发、批量、机器、JDK、Aeron 参数、节点数、持久化策略和完成条件。编码长度可以不同，因为这本身是结果。
- 编解码测试消费实际结果，避免无效计算被优化掉；端到端测试记录请求负载、排队、失败与背压，避免用拒绝更多请求换取较好延迟数字。
- 多次独立运行，交替 A/B 顺序，报告波动和异常；记录代码版本、schema、生成器和配置，保留原始结果。
- 第一轮保持现有 `byte[]` 边界。buffer 直写或池化优化若后续开展，应另列实验，并把所有权、内存上限及复制变化一起报告。

正式执行前，再确定场景数量、预热与测量时长、重复次数、资源预算及停止条件。当前没有测量结果，不指定虚构的提速倍数或收益阈值。

## 结果如何改变选择

在实验开始前，应结合目标业务明确可接受的延迟、资源预算和维护成本，避免看完结果后再挑有利指标。

| 观察结果 | 选择倾向 |
| --- | --- |
| 编解码与端到端均有稳定、实质收益，兼容与接入成本可控 | 在对应业务优先采用 SBE，评估扩大默认适用范围 |
| Codec 更快，端到端延迟接近，但 CPU 或 GC 明显下降 | 根据部署成本决定是否启用，不因延迟接近就否认资源收益 |
| 微观收益较小，整体收益落在波动范围内 | 保留现有默认，不为 SBE 额外增加业务负担 |
| 不同消息和业务差异明显 | 保留双实现，按应用场景选择，不宣布全局赢家 |
| 性能改善伴随兼容、恢复或业务一致性问题 | 不进入性能选型结论，先修复正确性问题 |

当前建议由此保持清晰：支持双实现和实测，默认优先照顾业务接入，性能敏感路径优先验证 SBE。将来是否调整默认项，由可复现的性能结果、兼容证据与实际维护成本共同决定。

## 已实现的接入方式与后续扩展

框架新增有界、不可变的 SBE 请求与结果绑定，业务提供 schema 及映射。当前严格匹配注册的 schema、template、version 和固定块长度，拒绝未知类型、未知版本和格式不匹配；不会猜测格式或回退默认编码。每次编码返回独立数组，实例可以并发调用，但业务映射不能共享可变 Flyweight。

仓库提供可执行的账户示例：[schema](../../hyperraft-transport/src/testFixtures/sbe/account.xml)、[业务对象](../../hyperraft-transport/src/testFixtures/java/io/hyperraft/transport/codec/sbe/example/AccountMessages.java) 和 [生成代码适配](../../hyperraft-transport/src/testFixtures/java/io/hyperraft/transport/codec/sbe/example/AccountSbeCodecs.java)。这些位于 test fixtures，供接入参考和双实现验证；业务类型没有进入框架生产代码。Gradle 使用固定的 SBE 1.39.0 生成代码，生成结果不手工维护。Agrona 2.5.0 只在适配器边界暴露。

默认接入方式改为配置选择，业务协议包负责提供映射。Spring Boot 使用：

```yaml
hyperraft:
  codec: sbe # 默认 record
```

业务包实现 `SbeSchemaProvider.register(builder)` 并声明 Java SPI 服务文件，启动时自动发现。共享同一种结果时复用同一个结果适配器实例，例如 provider 内注册：

```java
var receipt = AccountSbeCodecs.receipt();
builder.command(AccountSbeCodecs.credit(), receipt)
        .query(AccountSbeCodecs.balance(), receipt);
```

映射和服务文件随应用包发布后，选择 record 或 SBE 无需修改业务消息和 StateMachine。纯 Java 接入通过 Client Builder 的 `codec(CodecFormat)`、ServerConfig 的 `withCodec(CodecFormat)` 传入外部读取的选择；Spring Starter 自动绑定服务端，同应用的 Client 可复用 `HyperRaftProperties.getCodec()`。两端必须部署兼容的协议包与选择值，具体示例见 [配置契约](../03-Configuration/12-Application-Codec.md)。

**判断：对框架内置实现，配置选择比让每个应用手工连接两条 Codec 更合适。** 它减少组装重复，并让 A/B 实验保持同一应用包、只改变选择参数。业务仍负责新增字段或消息时的 schema／映射演进；配置不会把任意业务对象自动转换成 SBE 协议。缺失 SPI、空注册、冲突或错误配置在启动时失败，未注册的业务类型在使用时明确失败。默认继续选择 record；这属于接入方式改进，不构成 SBE 性能更优的证据。

已有手工注入入口保留，适合测试及自定义实现；SBE 配置与显式 Codec 覆盖同时出现时拒绝启动，避免悄悄忽略配置。启动配置也不意味着可以对已有日志直接切换编码，历史数据迁移边界仍按上文执行。

后续需要单独设计的内容包括业务 schema 演进、多版本读取、已有数据目录的编码迁移，以及自动生成 schema 的工具。涉及公共 API、模块依赖、线协议或存储契约的变化，仍应先更新相应 owning 设计。首版严格版本匹配不等于已经实现 SBE 的全部兼容演进能力。

本设计的首轮范围不包含自动 schema 生成工具、运行中热切换、RPC 传输替换或通用动态字段协议。SBE 类型保持在适配与应用协议边界内，Core／Consensus／StateMachine 不增加对生成访问器或 Aeron buffer 的依赖。
