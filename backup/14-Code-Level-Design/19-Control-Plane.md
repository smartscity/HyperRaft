# Control Plane：接口、服务、操作状态

**依据：**[控制面分层](../control-plane/01-Architecture-Layering.md)、[操作状态](../control-plane/08-Operation-State.md)、[PRD 范围](../../docs/01-PRD.md)。本轮设计到接口/状态机层；**不把生产控制面变为首版发布承诺**。

## 1. 类落点

| 包 | 类型 | 责任 |
|---|---|---|
| control.web | MembershipController / NodeController / SnapshotController / OperationController | DTO校验、HTTP映射 |
| control.application | MembershipService / NodeDrainService / OperationReconciler | 编排，不执行Raft算法 |
| control.security | ControlAuthorizer | principal/resource/permission校验 |
| control.operation | OperationStore / OperationRecord | 幂等注册、状态CAS、持久化审计 |
| client.control | ClientControl | 通过公共Client Protocol访问服务器 |
| runtime.security | ServerControlAuthorizer | 服务端每次验证管理授权 |

```java
public interface ClientControl {
    CompletionStage<MembershipView> getMembership(GroupId groupId);
    CompletionStage<ControlOperationResult> changeMembership(
        GroupId groupId, long expectedConfigurationLogIndex,
        OperationId operationId, MembershipChange change);
    CompletionStage<ControlOperationResult> transferLeadership(
        GroupId groupId, NodeId preferredTarget, OperationId operationId);
    CompletionStage<GroupInspection> inspectGroup(GroupId groupId);
}
public interface OperationStore {
    OperationRecord registerIfAbsent(OperationRequest request);
    boolean compareAndSet(OperationId id, long expectedRevision, OperationRecord next);
    OperationRecord load(OperationId id);
    List<OperationRecord> listReconcilable(int boundedLimit);
}
```

preferredTarget 可空代表自动选择；effective membership/observed configIndex 不足以证明某 operation 已完成，需检查请求语义与 authoritative result。

`ClientControl` 的客户端调用采用公共 `Request<T>` / `Response<T>` 信封，具体请求体按已定义的成员变更、切主或检查操作区分，操作结果体为对应 DTO（例如 `ControlOperationResult`）。Header 只负责身份、范围、关联和会话校验，`api.identity.OperationId` 仍是跨重试/重启的持久操作身份。HTTP DTO、`OperationRecord` 与通信信封各有生命周期，不共享可写结果对象。MembershipView 是 `GroupMembership` 的只读管理投影，不能写回替代共识规则。

## 2. REST 路由（LLD 具体化）

| HTTP | 资源 | 权限/结果 |
|---|---|---|
| GET | `/v1/groups/{groupId}` | group read；只读当前观察 |
| GET | `/v1/groups/{groupId}/membership` | membership read |
| POST | `/v1/groups/{groupId}/membership-operations` | membership.change；202+operationId |
| POST | `/v1/groups/{groupId}/leadership-transfers` | leadership.transfer；202 |
| POST | `/v1/nodes/{nodeId}/drains` | node.drain；202 |
| POST | `/v1/groups/{groupId}/snapshots` | snapshot.trigger；202 |
| GET | `/v1/operations/{operationId}` | resource-scoped authorization |

校验前失败使用 400/401/403；资源不存在404；expectedVersion冲突409；无 admission capacity429/503。返回202前必须先持久化可恢复operation；HTTP请求结束不能让operation丢失。

## 3. 操作状态机

```text
ACCEPTED → RUNNING → SUCCEEDED
                  → FAILED (confirmed failure)
                  → RECONCILING → RUNNING / SUCCEEDED / FAILED
```

register key 包含 principal namespace、用户幂等键和规范化请求digest；相同 key 不同请求返回冲突。多实例reconciler需 CAS/lease避免并发执行同一操作；没有 durable store 就不能标记为支持恢复的生产实例。

## 4. Reconcile 算法

```text
read operation + revision
query authoritative Group/Node state through ClientControl
if original operation is confirmed successful: CAS SUCCEEDED with result
else if authoritative evidence confirms this operation was rejected/not applied and still safe to retry:
     verify expected configuration/version again, bounded retry same operation identity
else:
     stay RECONCILING and schedule bounded future check
```

超时、Leader改变、control进程重启都不自动标记FAILED。NodeDrain包含每个Group子操作，部分成功不是全部完成；最终关闭前重新检查leader分布/quorum。

仅观察到目标 voters/learners、配置 index 或当前 Leader 与请求期望一致，不足以确认本 operation 执行成功；可能是其他 operation 造成的相同状态。缺少与原始 operation 身份关联的权威证据时保持 RECONCILING，并使用原身份安全重试或等待，不把 UNKNOWN 写成 FAILED。Joint 期间分别按旧/新 voters 多数派检查，NodeDiscovery 地址变更不改变成员资格。

## 5. 存储实施范围

测试/开发可以提供 `InMemoryOperationStore`，必须显式声明进程重启不恢复。生产实现需按部署选择真实持久化store并通过断电/并发CAS测试；当前压缩包没有决定数据库/HA模型，本轮不凭空选择 MySQL、Redis 或另一个 Raft group。

这个缺口只阻塞生产控制面的存储装配，不阻塞核心Raft/SDK/模拟器实施。外部Store adapter由控制面模块持有，不进入Core。

## 6. 测试

`CTRL-01` SDK bypass仍受服务端授权；`CTRL-02` register成功但发送前crash；`CTRL-03` membership成功但HTTP超时进入reconcile；`CTRL-04` 重复key不同请求409；`CTRL-05` 多Group部分drain；`CTRL-06` stale version不改变配置。
