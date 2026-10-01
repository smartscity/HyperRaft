# Replication / Commit：精确边界与流水线

**归属：**Core + Runtime replica/storage。依据：[Replication](../../docs/09-Raft-Protocol.md)、[进度](../07-Data-Structures/consensus/16-PeerReplicationProgress.md)、[ACK](../07-Data-Structures/consensus/18-ReplicationResult.md)。

## 1. Leader 写入与发送

`ReplicaAgent.onCommand` 完成身份/Leader/readiness/大小/credit 校验，再调用 `ConsensusEngine.propose` 分配 N。Runtime 保留 canonical command bytes 与完整 Buffer lease，同时启动本地 append 和各 peer 的独立复制。

每个远端 Replica 包括 Learner 均有 `PeerReplicationProgress`；只有 voters 参与 quorum。`nextIndex` 是尝试发送进度，不是 durable acknowledgement；只有经过匹配检查的 ACK 能推进 `matchIndex`。

`ReplicationExchange` 保存 `(requestId, peer, groupId, term, logGeneration, sessionGeneration, prevIndex, lastSentIndex)`。每个 `Request<Replication>` 的 Header.requestId 关联一个 pending exchange；`Response<ReplicationResult>` 须核对 Header、认证连接及该完整上下文。`matchIndex` 不得超过本次可证实前缀，不能直接使用 Follower 任意本地 WAL 末尾。迟到冲突回复也不能回退已证实的 matchIndex。

## 2. Follower：校验、冲突与 durability

```text
on Request<Replication> after validated Header:
  validate frame/auth/Group and current protocol phase
  reject lower term
  on higher term: fence old authority, stage hard state
  verify prevLogIndex / prevLogTerm, including snapshot boundary
  if prefix mismatch: reply conflict after required term persistence
  scan incoming entries for first actual term conflict
  if conflict <= commitIndex: quarantine; never truncate committed entries
  if conflict exists:
      increment logGeneration
      schedule ordered truncate-before-replacement
      reduce only uncommitted local durable/accepted tail facts
  retain matching entries; append only missing/replacement entries
  matchedThrough = prevLogIndex + incomingEntryCount
  associate this matched prefix and leaderCommit with current leader epoch/log generation
  after relevant term, truncation and append are durable:
      respond success for matchedThrough
      reevaluate follower commit ceiling
```

空 entries 不应截断 Follower 额外未提交后缀。相同 index+term 但检测到不同校验内容属于损坏/协议异常，不靠静默覆盖修复。

## 3. Follower Commit 的准确公式

```text
candidate = min(validatedLeaderCommit,
                verifiedMatchingPrefix,
                localDurableIndex)
commitIndex = max(commitIndex, candidate)
```

`verifiedMatchingPrefix` 来自**当前合法 Leader、当前 logGeneration 下已验证的 Replication 前缀**；单个空心跳只证明其 `prevLogIndex`。不能因为 Follower 自己仍有 index=200 的旧后缀，就把 Leader 只证明到 100 的消息当成可提交到 200。

同一有效 Leader epoch 内允许聚合已验证的匹配边界和 leaderCommit；配置/截断/Leader epoch 改变时废弃未兑现的旧证据，已经提交的索引不回退。durability completion 到达后重算，不要求 Leader 为同一边界再发送一遍。

**基线修正：**原文只取 `min(leaderCommit, lastDurableLogIndex)` 缺少匹配前缀约束。本轮已同步修正协议正文与相关交互说明。外部对照仅使用 Raft Figure 2 的匹配边界规则，不改变 HyperRaft 自身更严格的 durable ACK 要求；见 [24](24-Design-Decisions-Source-Alignment.md)。

## 4. Leader Commit 计算

```text
on valid local durability OR peer replication progress:
  if no longer leader: do not compute as old leader
  limit = localDurableIndex
  q = quorumPolicy.replicatedIndex(effectiveMembership, peerProgressIncludingDurableSelf)
  N = largest index <= min(limit, q) whose log term == currentTerm
  if N > commitIndex:
      advance commitIndex to N
      retain committed dispatch range for StateAgent
      schedule leaderCommit propagation immediately, independently of client response
      enqueue a durable recovery checkpoint when credit is available
```

稳定配置选择 voter matchIndex 的多数派阶位；Joint 计算 `min(quorumIndex(old), quorumIndex(new))`。不能对 old∪new 取一次多数派。Leader 已不属于目标配置时不贡献 self 票，但本地 durability 仍是本实现的提交门禁。

配置条目分界按 [07](07-Membership-Transfer-Algorithm.md) 串行处理，不能跨过尚未合法激活的配置边界直接批量计票。

## 5. 乱序与回退

| 场景 | 行为 |
|---|---|
| F1 慢、F2 快 | Local + F2 足够即可 Commit；没有等待两条分支结束的 barrier |
| 旧 ACK 晚到 | term/exchange/logGeneration 不匹配：不更新进度，仅回收对应资源 |
| 旧 conflict 晚到 | 不将 nextIndex 回退到已确认 matchIndex 以下；废弃过期 probe |
| 有 conflictTerm hint | 在本地 term 索引寻找相应末尾，跳转重试；没有 hint 则保守回退 |
| 需要的前缀已 compact | 进入 SnapshotInstall，不猜测 prevLogTerm |
| Storage 失败 | 不能承诺 durable；Group 隔离并终结/标记未知请求 |
| State queue 满 | 保留 `(lastDispatched, commitIndex]`，下一轮重试，不能丢掉已 Commit 区间 |

## 6. 初始流水线实施选择

**LLD 决策：**首个正确性版本允许每 peer 有界多个 exchange，但同一 Group 的物理存储操作按递增 `storageSequence` 串行；截断是 generation fence。pipeline window 从配置读取并在启动验证，不用无界 Map。开发初期可在测试 profile 将 window 设为 1，但不把它冒充最终性能结论。

明确分离：Accepted Log → Durable Replica Progress → Commit → void Apply / Runtime output finalization → Sink Delivery。submit 在 Apply 与输出恢复边界完成后返回原始 `LogPosition`，没有业务 apply Response；不能把本地 output journal durable 或 Kafka ACK 当成源 Group 的 quorum。

## 7. 验证样例

`REPL-01` Leader 和 F2 在 N durable、F1 完全无响应，必须可提交当前 term N。

`REPL-02` Follower 持有旧后缀到 200，收到只匹配到 100、leaderCommit=150 的请求，commit 不得超过 100。

`REPL-03` 本地 N 在写盘、消息已证明到 N，先不 apply；对应 force 完成后才允许推进。

`REPL-04` 多数派持有旧 term 的 N 不能直接 Commit；当前 term 的 M 提交后可包含此前前缀。

`REPL-05` conflict<=commit、late ACK、截断后旧 completion、已提交区间队列满均必须有确定性测试。
