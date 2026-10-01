# Configuration 与 Composition Root

**依据：**[统一线程资源](../08-thread-model/Thread-Resource-Factory.md)、[Client](../05-System-Architecture/02-Client-Architecture.md)。本轮不建立大一统 Configuration 类。

## 1. 类型与所有者

| 类型 | 所属模块 | 内容 |
|---|---|---|
| NodeConfig | runtime.config | 身份、group registrations、data roots、thread/resource profiles |
| ClientConfig | client.config | cluster/bootstrap、codec、request与completion预算 |
| GroupRegistration | runtime.node | `Supplier<? extends StateMachine>`、ApplicationCodec；由 NodeConfig 的 GroupId 映射定位本地注册值，execution profile 与 bootstrap membership 属于相应配置/协议权威；直接保存业务构造方式 |
| ConsensusParameters | core.consensus | 经过校验的协议数值；无文件/线程对象 |
| StorageProfile | storage | WAL/force/segment/本地空间阈值 |
| CodecLimits | codec | 各family编码/解码上限与格式版本 |
| SinkConfiguration | sink.spi | 保存 Sink 声明的版本化 commandTypes，不混入 Kafka credentials |
| ExporterConfig | observability | scrape服务与有限label策略 |

成员配置初始化后以 Raft 配置日志为权威；重启时不能用 YAML 重新覆盖 GroupMembership。节点线程数、Endpoint 和 credentials 不作为 Members 字段。Members 只是一份不可变 voters/learners 名单，不能成为第二份配置 authority。

## 2. NodeRuntime 装配

```text
NodeConfigValidator
 → RuntimeExecutionRegistry + RuntimeThreadFactory
 → owned arenas / queue budgets / return credits
 → Codec registries and format/profile compatibility
 → physical Storage stores
 → Transport resources and pre-resolved NodeDiscovery
 → per-Group GroupRegistration with StateMachine Supplier
 → StateAgent invokes registered Supplier once per local Group
 → NodeRuntime rejects duplicate StateMachine object identities before initialization or activation
 → StateAgent initializes, restores verified snapshot and replays committed suffix
 → StateBinding with one StateAgent owner
 → pure Replica/Log/ConsensusEngine
 → RuntimeEventSource / RuntimeCursorStore adapters
 → optional Sink/Snapshot/Archive and observability adapters
 → start consumers; restore Groups; activate protocol; open permitted ingress
```

组合根集中在 `HyperRaftNode.open → NodeRuntime.assemble`。完整首版的类型可检查注册形状见 [03](03-Public-API.md)：Runtime 直接读取每 Group 的 GroupRegistration；注册值保存创建完整 StateMachine 的 Supplier，StateAgent 在其 owner 上为每个本地 Group 创建独立实例并驱动生命周期。MVP0 保留统一 StateMachine 契约但不激活 Sink。具体协议类使用构造器注入必需依赖，不从静态 ServiceLocator 读取通用 Context。

## 3. 线程资源落实

RuntimeThreadFactory只负责受管构造，RuntimeExecutionRegistry持有句柄并执行启动/关闭。每个Agent使用固定owner线程，不把7类Agent塞进共享业务线程池。

Control slow executor/adapter bridge按已有默认线程与队列创建，核心队列用有界ring不走通用executor。`newBoundedExecutor` 的内部拒绝可用显式抛出+边界转换，绝不在Agent调用线程执行CallerRuns；外部任务已经注册则保存DEFER/RECONCILING状态，不把拒绝等同业务取消。

## 4. 启动前必须拒绝的配置

- completion预算小于同时在途操作需求；多个ReplicaAgent汇入一个StateAgent但等待槽不足。
- storageAgents>1却指向同一WAL写域；Group被两个StateAgent/ReplicaAgent绑定。
- 不支持的compression/schema，缺少历史profile可执行版本，或Snapshot超过恢复内存预算。
- 同一Node对同一Group配置多个Replica；voters为空/与learners重叠。
- 已创建Group的bootstrap membership与日志矛盾；应报告差异而不是覆盖。
- 启用管理写入口但无server-side authorizer；默认拒绝。
- 配置或ID被当作文件路径而未验证编码。

## 5. 配置变更分类

| 变更 | v1处理 |
|---|---|
| voter/learner | Raft配置日志，不是热改本地文件 |
| application/event execution profile | 版本化Group级变更；未设计在线升级时要求停机协调 |
| owner线程数/队列容量 | 受控重启或显式drain迁移，不原地换数组 |
| diagnostics开关/有界采样 | 可通过验证后的本地运维策略调整 |
| Sink routing含义 | versioned commandTypes registration，从明确输出位置生效 |

## 6. 关闭失败回滚

open中途失败逆序释放**已经成功创建**的资源；未启动线程不等待join，非本节点拥有的Driver不close。未注册成功的Group不开放业务。不可恢复错误经结构化启动结果报告，不启动半个可用系统再静默吞掉失败。

测试：`CONF-01` 非法credit/ownership提前失败；`CONF-02` 第N个资源创建失败无泄漏；`CONF-03` 重启不覆盖membership；`CONF-04` 当前profile与历史不兼容拒绝Group服务。
