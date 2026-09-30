# HyperRaft Design Index

设计文档遵守 Single Responsibility Principle：**一个事实只允许一个 Source of Truth。**

修改规则：

| 设计事实 | 唯一文档 |
|---|---|
| 产品目标/范围/SLO | `01-PRD.md` |
| 总体技术架构/原则 | `02-TRD.md` |
| 统一术语 | `03-Ubiquitous-Language.md` |
| 领域模型/字段/Invariant | `04-Domain-Model.md` |
| Package Ownership/依赖 | `05-Package-Architecture.md` |
| 核心类与设计模式 | `06-Class-Design.md` |
| Agent/线程/Queue | `07-Thread-Model.md` |
| Hot Path/性能规则 | `08-Performance.md` |
| Safety/Recovery/Durability | `09-Correctness.md` |

其他文档不得复制上述定义，只引用对应文档。

设计优先级：PRD → TRD → 专项设计 → AGENT.md → Code。

## Design Flow

```text
PRD
→ Raft Protocol Capability
→ Domain Model
→ Ownership
→ Class Design
→ Thread Model
→ Code
```

Protocol capability/function definitions are owned by `10-Raft-Protocol.md`.

Do not convert a protocol feature name directly into a Java class name.

- Raft 功能/协议机制 → `10-Raft-Protocol.md`
