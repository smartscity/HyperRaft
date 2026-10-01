# 实施切片与直接验收断言

**依据：**[原施工阶段](../../docs/13-Delivery-Phases.md)。本章不新增开发管理规范，只把LLD按依赖映射到可编码切片。下面的测试ID是待实施的测试规范，不代表已存在或已运行的仓库测试。

## 1. 顺序

| 切片 | 生产落点 | 前置 | 本切片完成判据 |
|---:|---|---|---|
| 1 | api类型、core逻辑类型、codec framing | 无 | 类型/编码golden tests，非法值拒绝 |
| 2 | ConsensusEngine Election/Replication/Quorum | 1 | 无真实线程/网络的确定性协议测试 |
| 3 | WalStore/HardState/CommitCheckpoint | 1 | crash/torn-write/force failure恢复测试 |
| 4 | Runtime队列、credits、Buffer、Replica/Storage交接 | 2,3 | 饱和和late-completion不丢正确性工作 |
| 5 | StateAgent/幂等/Runtime输出/EventJournal | 4 | committed-only Apply、确定性输出、异常隔离 |
| 6 | ReadIndex Batching+Query | 2,4,5 | fresh quorum/Apply barrier/epoch/cancel全路径 |
| 7 | Snapshot/Install/Recovery | 3,5 | 原子发布、恢复、安装并发fence |
| 8 | Aeron Transport+Client SDK | 4,6 | 真网络3voter端到端、路由/UNKNOWN结果 |
| 9 | Membership/Transfer/Shutdown | 2,7,8 | 全配置阶段crash与主动切主 |
| 10 | Sink Replay+可观测+Control接口 | 5,7,8,9 | 至少一次/幂等、进度恢复、授权 |

不必等所有系统文档写完再编码；先用本轮明确的接口做一个切片，后续不能用stub替代关键durability来宣称端到端安全。

## 2. 可执行场景样板

### REPL-02 · Follower旧后缀不能被错误提交

Given：Group A/B/C；B有已提交前缀≤90及本地旧日志91..200。

When：A的合法请求只验证/替换到100，并携带leaderCommit=150；B的localDurableIndex仍可能暂为200。

Then：B的commitIndex≤100；StateAgent不能收到101..150；旧200不被当作当前Leader确认。进一步接收并durable匹配到150后才可推进。

### READ-05 · 查询期间Leader epoch失效

Given：batch在term7已获有效quorum、readIndex=100，StateAgent已Apply到100。

When：query运行前、运行中、运行后/ReplicaAgent返回前分别插入退位事件。

Then：保守v1策略不向客户端完成已失效epoch的成功；query不修改State；callback最多一次；物理payload直到真正不再读取才释放。

### SNAP-05 · 安装与旧工作竞争

Given：Snapshot S=200已验证，StateAgent仍持有generation3的待执行工作。

When：进入install fence，发布generation4 snapshot，随后generation3完成迟到。

Then：旧完成仅释放对应资源，不回退/推进generation4 State；state与Core边界一致才开放业务。

### SINK-03 · ACK成功但Cursor未落盘

Given：event(account,100,0)已经被Matching持久处理。

When：源Leader在ACK返回后、cursor force前crash。

Then：新owner可以重复发送原position；Matching原子去重；来源不会产生新的eventPosition来绕过去重；cursor不跳过缺口。

### Q-02 · 终结竞争

Given：一条请求已预留work、completion和payload credit。

When：成功、timeout、cancel、generation replacement按全排列到达。

Then：客户端只有一个terminal；所有底层使用者结束后资源归零；不得因为先超时就释放仍被Storage持有的Buffer。

## 3. 模拟器接口

`ManualNanoClock`、`DeterministicNetwork`、`FaultyStorage`、`DeterministicScheduler` 属于已有计划的 simulator/测试代码，不成为生产模块抽象。协议测试操控消息/force完成顺序，不用Thread.sleep猜并发。

提交trace至少记录Group、term、generation、operation、event类型、log index和seed；生成复现脚本不输出业务敏感payload。用回放seed定位差异，不能以重跑一次通过掩盖失败。

## 4. Build 与验证命令

### 本轮修订新增的验收场景（设计测试，尚未执行）

| 领域 | 必须断言 |
|---|---|
| StateMachine / Runtime 输出 | `void apply` 无业务返回；query 只读；在线/replay 同输出字节与顺序；类型筛选不进入无关 Sink；Apply 失败无部分输出外泄、Group 隔离 |
| StateMachine lifecycle / Snapshot | Supplier 为每本地 Group 创建独立实例；同一对象重复返回在 initialize 前拒绝并只 close 一次；不同对象共享可变 backing state 的业务测试失败；选主不重建；构造/initialize/Codec 解码/restore/replay 失败均不以空状态开放且已分配资源释放；StateAgent 在 capture 前固定 finalized appliedIndex，Runtime metadata 的 logIndex/term/appliedIndex 与业务 Snapshot 同一边界；Codec 不读复用中的 live State；正常/失败/取消/关闭时最后消费者完成后 Snapshot.close 恰好一次，之后才 StateMachine.close |
| 写入 / 幂等 | Commit + Apply/finalization 才返回 LogPosition；丢响应 UNKNOWN；同 key/同 digest 返回原位置且不重复效果/事件；同 key/不同 digest 权威冲突 |
| Bytes / credit | 包装共享同一有效区间；slot 重用、跨 Agent 多消费者、超时/取消/关闭和迟到完成均不悬空、不双释放；已接纳 completion 不丢 |
| Header / Codec | requestId、认证来源、scope、family、sessionGeneration、term/electionId/phase/logGeneration 匹配；迟到响应与恶意长度/重复字段/未知 required 扩展/版本 fail closed；v1 ID 不变、v2 golden bytes |
| 选举 / 复制 | self-vote/授票 force 门禁；旧 electionId/旧 generation 不计票；空 entries 心跳仍做 prefix/commit-ceiling 检查；Joint 双多数派与 current-term Commit |
| 成员 / 恢复 | GroupMembership 配置激活点、snapshot/重放一致；bootstrap 不覆盖恢复规则；未知/损坏状态不开放服务 |
| 性能 | 对比 Bytes/DirectBuffer 访问与批量路径、Header 诊断开关；记录 allocation/op、跨边界复制字节、吞吐、p99/p999 和 CPU/内存；无测量不宣称零成本 |

这些断言要映射到未来实际测试名和失败注入夹具；当前仓库没有生产源码或可执行 Gradle 测试，不能把表格当作通过记录。

压缩包不含Gradle工程，因此不能在此宣称存在 `checkArchitecture`、`simulatorTest` 等任务。实施时把各测试绑定到真实Gradle任务，再记录实际命令和结果；设计文档不要冒充CI执行日志。

模块依赖图可静态检测；single-owner并发和持久化边界需要运行时/故障测试。性能测量按原benchmark计划，尤其禁止用无fsync的HyperRaft对比durable模式的JRaft。

## 5. 发布判断

此目录解决“怎么实现”，不代替源码review、完整协议模型检验、真实文件系统crash测试、三节点集成和长期压测。详情见交付时实际运行的 [25](25-Validation-Report.md)。
