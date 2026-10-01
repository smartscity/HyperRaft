# Client SDK：连接、路由、重试与完成线程

**依据：**[Client Architecture](../05-System-Architecture/02-Client-Architecture.md)、[Connect Flow](../flows/01-Client-Connect-Flow.md)。外部 facade 签名唯一来源为 [03](03-Public-API.md)。

## 1. 核心类与接口

```java
public interface ClusterDiscovery {
    CompletionStage<GroupDirectory> resolve(GroupId groupId, Duration timeout);
}
public final class GroupRouter {
    public RouteResolution route(GroupId groupId, ReadConsistency consistency);
    public void onLeaderHint(GroupId groupId, LeaderHint hint);
    public void invalidate(GroupId groupId, long observedRouteGeneration);
}
public final class RequestPolicy {
    public RetryDecision decide(RequestAttempt attempt, RequestException failure);
}
public final class RequestTracker {
    public AdmissionResult register(PendingRequest request);
    public void onResponse(ClientResponse response);
    public int expire(long nowNanos, int budget);
}
```

SDK 的 `ClusterDiscovery` 聚合 Group 存在性与路由信息；基础 `NodeDiscovery.resolve(NodeId)` 仅解析 Endpoint。GroupRouter 不从注册表推导 voting membership，也不选 Leader。路由缓存是提示，服务端总要重新验证请求。

## 2. open/connect 状态

```text
Client: NEW → OPEN → CLOSING → CLOSED / FAILED
Group handle: RESOLVING → BOUND (route may be unknown) → parent CLOSED
```

open 创建有限 SDK 资源，校验 cluster identity、codec/profile、最大请求大小。connect 解析 Group、建立 logical handle，传输 publication 可以共享/lazy。暂时没有 Leader 时可返回 BOUND-but-unroutable handle；submit 在自己的 deadline 内刷新或失败，不需要用户重建 client。

未知 Group、cluster mismatch、credential invalid 不等于“暂时没有 Leader”。对不同错误分别处理。

## 3. submit 时序

```text
user thread validates immutable command and schema
→ reserve SDK in-flight + payload + completion budgets
→ allocate Header.requestId in session generation; retain logical IdempotencyKey across attempts
→ publish to ClientTransport owner
→ resolve Leader route and encode one wire representation
→ offer with bounded retry scheduling
→ receive Response<LogPosition> or Response<QueryResult> and verify authenticated source, Header scope/requestId/sessionGeneration, Group and body type
→ copy/decode owned result; translate remote failure data into RequestException at SDK boundary
→ complete Future on bounded SDK completion executor
```

**LLD 决策：**每 SDK 默认一个 I/O owner、一个 completion executor（1 线程、1024 outstanding 的统一 budget），由 `ClientExecution` 集中建立。数值是客户端新增初始配置，不改服务端 08-thread-model 的 per-Node budget。用户自己的同步 continuation 可能阻塞 completion 线程，所以它绝不运行在 ReplicaAgent 或 Aeron poll owner 上；满载时限制新 admission，不能把已接受 completion 丢弃。

SDK codec 的用户实现必须满足有界、不可阻塞契约；对不满足的适配器使用明确的调用线程/受限桥接，不能暗中加无界池。

## 4. 重试状态

| 阶段 | 结果语义 | 动作 |
|---|---|---|
| offer 尚未成功 | 尚未交给 transport | 在 deadline 内重试连接/背压 |
| offer 成功，未收到服务端确认 | 执行结果未知 | 非幂等写默认不自动重放 |
| 收到 admission 前拒绝 | 确认未接受本次尝试 | 可依政策刷新后重试 |
| 确认 Commit/Apply 结果 | 已完成 | 一次性终结，晚回复丢弃 |
| socket/timeout/step-down | 不能推出 rollback | 根据 IdempotencyKey 判断是否允许重试 |

新尝试可有新 attemptId，但逻辑请求、IdempotencyKey、canonical command 内容不变。leader hint 必须属于配置允许的 cluster/node；hint 只更改路由，不授予权限。

`ClientResponse` 是 SDK 内部已解码交接值，不是第二种通信信封；它必须携带通过校验的 Header 身份和属于本次 attempt 的结果或错误。收到正常 `LogPosition` 只因服务端完成契约才可视为 Commit + Apply/finalization 的证明，不能从裸位置值或 append ACK 推断。`QueryResult.result` 是业务 `Result<?>` 的 owned 值。

## 5. Deadline

SDK 保存本机 monotonic deadline。跨机器传递**剩余时长/预算**，服务端以自己的 monotonic clock 建立本地 deadline，不能直接比较不同进程的 `System.nanoTime()`。这不能消除网络耗时，但可以保守扣减预算；超时从不证明写未执行。

在每次重试、排队、发送、应用执行前检查余量；没有剩余预算不产生下一次尝试。重试次数与退避有上限，未知 Leader 不可触发紧循环。

## 6. close

停止 admission → 尝试有界完成已接受请求 → 期限到后以正确 outcome 终结仍未确认请求 → 释放 publication/transport lease → 停止 completion executor。内嵌/共享 Aeron Driver 不是 SDK 所有时不能关闭它。

## 7. 测试

`SDK-01` open 不创建服务器；`SDK-02` BOUND/noLeader 恢复路由；`SDK-03` 同 group 不同 SDK 不共享请求 correlation；`SDK-04` offer accepted 后丢响应必须 UNKNOWN；`SDK-05` 无 key 不自动重放写；`SDK-06` 用户 callback 阻塞不阻塞 I/O；`SDK-07` close 与重试并发恰好一次完成。
