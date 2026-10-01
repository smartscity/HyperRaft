# ReadIndex Batching：方法、状态机与异步读执行

**归属：**`runtime.read`，ReadBatcher 是每 Group 的逻辑状态，无独立线程。依据：[ReadIndex 调度和默认值](../08-thread-model/13-ReadIndex-Batching.md)、[预算](../08-thread-model/12-Queue-Handoff.md)。本文件不重复维护容量和 64/50µs 等参数的默认表。

## 1. 方法签名

```java
public AdmissionResult admitRead(QueryRequest request, long nowNanos);
public int flushReadBatches(long nowNanos, int workBudget);
public void onReadConfirmation(NodeId peer, ReadConfirmation response);
public void invalidateReadEpoch(GroupId groupId, long previousEpoch);

// StateAgent-owned registry
public AdmissionResult register(PendingRead read);
public int onAppliedProgress(GroupId groupId, long appliedIndex, int queryBudget);
public int expire(long nowNanos, int workBudget);
```

前四个方法分别落在 ReplicaAgent/ReadBatcher，后三个在 `PendingReadRegistry`。`ReadProbe` 是 fresh quorum 确认请求体，经 `Request<ReadProbe>` 发送；`ReadConfirmation` 是独立结果体，经 `Response<ReadConfirmation>` 收取；每个 Peer 的 Header.requestId 独立，barrierId 标识同一批屏障。接收 Peer 仅在认证来源、Group、term、有效 Leader 身份和本地协议状态匹配时确认；它不因 ReadProbe 修改日志、授票或凭 Header 宣称权威。普通空 entries 心跳仍是 `Request<Replication>`，执行前缀匹配和 commit ceiling，不被 ReadProbe 替代。网络发送仍由 ReplicaAgent 完成，不让 Batcher 直接操作 Aeron。

## 2. 状态

```text
QUEUED → SEALED → CONFIRMING → WAITING_APPLY → EXECUTING → COMPLETED
    └──────────────→ EXPIRED / CANCELLED / INVALIDATED / FAILED
```

`ReadBarrier` 的 key 包含 GroupId、term、membershipGeneration、leadershipEpoch、barrierId。它保存**发送 fresh confirmation 前**捕获的 `readIndex`、纳入本批的请求集合和 voter acknowledgement bitmap。`PendingRead` 引用该批次及自身 deadline/result credit；字段在 [26](26-Supporting-Types.md)。

## 3. 算法

```text
admit(request):
  require leader, group ready, supported LINEARIZABLE mode
  require current-term committed entry already exists
  validate remaining deadline
  atomically reserve read admission + state wait + terminal completion + payload budgets
  append request to this Group's pending batch; never one full-size array per Group

flush(batch):
  drop independently expired requests and release their tokens
  seal only arrived requests; capture readIndex = current commitIndex
  bind term, membership generation and leadership epoch
  send Request<ReadProbe> with fresh context through ReplicaAgent

on confirmation:
  validate authenticated Peer, Header scope/requestId/sessionGeneration and pending barrier context
  reject old heartbeat, wrong group/context, non-voter or superseded epoch
  process a genuinely higher term before normal correlation rejection
  add valid voter once
  on valid stable/joint quorum:
    mark barrier confirmed
    hand each live read to StateAgent using pre-reserved wait/completion credits

StateAgent duty cycle:
  process committed Apply with bounded fairness
  for reads whose readIndex <= local finalized appliedIndex:
    check expiry and published read epoch
    execute read-only query in StateAgent ownership
    freeze/copy Result<?> into caller-owned QueryResult before subsequent state mutation
    publish exactly one terminal completion
```

不能在收到 quorum ACK 后才随意取一个更大的 commitIndex；那可能超过本次确认所对应的安全状态。later arrival 永远进入下一次有效 fresh round，除非将来另有证明的合并算法。

## 4. 跨 Agent 失效与结果门禁

LLD 采用现有保守策略：角色/term/membership 变化使尚未完成的读失效。ReplicaAgent 将只读 `ReadEpoch` 的新版本以 release 语义发布；StateAgent acquire 检查后执行，结果回到 ReplicaAgent 还要再次检查 epoch 与 request terminal state。

epoch 检查与业务函数调用之间仍可能发生退位；不声称一次 volatile 检查就是跨线程原子锁。查询是只读，因此允许执行结果被弃用；只要结果尚未向客户端完成，ReplicaAgent 不发过期成功。已经建立有效屏障并已完成的读不追溯撤销。

## 5. 单个请求超时与批次超时

一个请求过期只取消它，不自动取消同批其他未过期请求。只有无存活请求或批次 authority/context 失效才整体释放 barrier 状态。执行开始后的取消不能提前释放仍被用户 query 读取的参数；逻辑完成与物理资源回收分开。

`CompletionToken.tryComplete` 控制一次性结果，`BufferLease` 的最后引用回收控制内存释放；客户端取消不撤销已提交写，也不能释放仍在使用的 read buffer。

## 6. Follower/STALE

STALE 不经过 ReadBatcher；仍经 StateAgent 串行 query，返回实际观察的 appliedIndex。BOUNDED_STALENESS 没有验证证据时返回 UNSUPPORTED，不偷偷降级。Follower Linearizable、Lease 不在本首版实现。

## 7. 必须验证

`READ-01` 本 term 未 Commit 不能建屏障；`READ-02` 旧 ACK/后到请求不能复用屏障；`READ-03` old/new quorum；`READ-04` appliedIndex 不足等待不阻塞；`READ-05` 失效发生在查询前/中/后分别验证返回；`READ-06` 单请求超时不饿死同批；`READ-07` pending/return capacity 饱和不泄漏；`READ-08` 读写混合不会因大量读耗尽 Apply 的保留资源。
