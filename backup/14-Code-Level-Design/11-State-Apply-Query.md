# StateAgent：Apply、Query、幂等与事件边界

**依据：**[StateAgent](../08-thread-model/02-StateAgent.md)、[StateMachine](../07-Data-Structures/application/16-StateMachine.md)、[业务装配](03-Public-API.md)。**Owner：**每个 `StateBinding` 引用的 StateMachine、IdempotencyTable、输出 finalization 与 finalized appliedIndex 只由 StateAgent 访问或修改。

## 1. 组成与装配

| 类型 | 责任 | 不承担 |
|---|---|---|
| StateBinding | StateAgent 内持有 Group 的唯一 StateMachine 引用、schema/profile、完成位置与 pending finalize；不另管生命周期 | 共识与网络 |
| IdempotencyTable | 同 key digest 核对、原始 LogPosition 和完成状态 | 跨 Group 事务 |
| PendingReadRegistry | 屏障、deadline 与安全 Query 调度 | ReadIndex quorum |
| RuntimeEventSource | 可恢复事件访问 | 直接改 State |

Runtime 按 GroupRegistration 直接取得业务提供的状态机构造方式。`GroupRegistration` 保存 `Supplier<? extends StateMachine>`；StateAgent 对每个本地 Group 调用 `get()` 得到独立实例，在 owner 上 `initialize()`，恢复有效快照（如有），重放已证实提交的后缀，之后才标记业务就绪。构造/初始化/恢复失败均清理已创建实例并拒绝服务；选主不重建。MVP0 不激活 Sink 输出、Query、快照路径，完整首版的契约仍保留。

## 2. Apply 与完成顺序

```text
on StateWork(fromExclusive, toInclusive, generation):
  validate Group generation, contiguous committed range and owned payload leases
  next = finalizedAppliedIndex + 1
  for each entry in order:
    if protocol-only: advance bookkeeping without business apply
    else:
      decode with pinned application profile
      check optional IdempotencyKey and canonical command digest
      same key + same bytes: reuse original completed LogPosition; no repeated effect/output at this new index
      same key + different bytes: authoritative idempotency conflict; preserve original record
      new key: invoke void StateMachine.apply(command)
               on normal return form one internal output from frozen Command type/content, Group and original log position
               stage output, digest and original position; on exception isolate Group with no deliverable output
      ensure recoverable output/finalization boundary before publishing success
      advance finalizedAppliedIndex and report progress to ReplicaAgent
      complete local write with original LogPosition only after Commit + Apply/finalization
```

The StateProgressRecord carries appliedIndex, requestLogIndex and an optional original LogPosition; it carries **no apply Response**. A duplicate retry can occupy a new Log index, but its business effect/output is not repeated. Its ACK uses the original completed execution position, not the retry's index. For an idempotency conflict, SDK completes exceptionally with RequestException(REJECTED), never a fake business Result. Business-level expected rejection remains deterministic state behavior, not a platform exception. A normal `void` return supplies only the platform result “Apply completed”; Runtime cannot learn a business accepted/rejected branch from it.

## 3. 失败不能隐藏回滚

If business apply mutates its internal state and then throws, Runtime cannot generically roll back arbitrary Java objects. Isolate this Group in APPLY_FAILED: no next Apply/Query/Snapshot or client success, no partial output publication, no skip of the failed log index. Other Groups continue. Recovery uses a verified prior snapshot and committed Log or an explicit business fix, never the partially mutated instance. Business code should validate predictable conditions before mutation or implement its own atomic transition.

## 4. Runtime 输出 finalization（完整首版）

Before admission, Runtime reserves the worst-case one-output encoding/finalization work and return credits; exhausted budgets reject/defer according to the existing overload policy before state mutation. For each new successfully applied Command, StateAgent forms exactly one internal `EventEnvelope` from its already frozen Command type, schema version, owned encoded content, source Group and original log position. No business publisher, mapping callback, follow-up Query or StateMachine state inspection participates. Protocol-only, duplicate and conflicting entries form no output; the EventJournal still records a finalized empty interval for scan progress. An exception during Apply has no successful output and isolates the Group. The `void` API exposes no business branch result, so the record represents only completed Apply.

EventJournal holds the versioned output bytes and completion watermark. StorageAgent writes it asynchronously; StateAgent does not block. While state has changed but finalization is pending, this Group does not schedule the next Apply/Query/Snapshot; other Groups continue. The journal is recoverable from retained WAL, valid snapshots and the pinned execution profile, not a second consensus log. Online and replay derive the same record from the same frozen Command; replay never calls Sink or an external adapter. Sink notification is best effort; recoverable source and fenced cursor drive delivery. Output durability/finalization, appliedIndex, idempotency completion and client confirmation follow the write flow in that order.

## 5. 幂等与 Query

IdempotencyTable keys include Group and caller namespace. Values contain canonical digest, original LogPosition and completion state, never an apply Response. It is rebuilt by snapshot/replay; no local-time TTL. Capacity exhaustion has a bounded explicit admission policy; a replay-incompatible eviction is forbidden. Same key/different bytes does not erase the old completed record.

StateAgent calls `StateMachine.query(query)` only after a valid ReadIndex or explicitly permitted stale-read barrier, with no pending finalization/install and a valid epoch/deadline. Query is read-only, returns business `Result<?>`, . Before the next Apply mutates internal state, StateAgent copies/encodes the result into owned caller-valid data. `QueryResult.result` holds that business Result plus observed index/consistency metadata; communication `Response<QueryResult>` adds only Header and transport correlation.

## 6. Batch/fairness and validation

Apply/Query budgets follow the thread model. Batching changes bookkeeping, not original output log index. A failed entry stops its suffix, while a validated successful prefix may finalize. Generation changes split a batch. Required scenarios: ordered no-response Apply; uncommitted entries not applied; same-key repeat has no repeated effect/output and returns original position; different bytes conflict; partial mutation failure isolates Group; pending output finalization blocks this Group's Query; Query result remains stable after later Apply; online/replay output bytes and order match; Sink filtering skips unrelated Command types without losing cursor continuity.
