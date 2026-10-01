# Snapshot：捕获、原子发布与远端安装

**归属：**StateAgent 驱动 StateMachine 捕获，Runtime 绑定 [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md)，SnapshotAgent/Codec 编码，StorageAgent 发布。依据：[Snapshot UML](../uml/06-Snapshot-Sequence.md)、[StateMachine](../07-Data-Structures/application/16-StateMachine.md) 和业务 [Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md)。

## 1. 类型与边界

`Snapshot` 仅是业务状态的稳定捕获，`StateMachine.capture()` 与 `restore(snapshot)` 均不接收 Raft 位置或持久化视图。Runtime 的 `SnapshotMetadata` 记录 snapshotId、logIndex、term、appliedIndex 和 **该 index 的 GroupMembership**，不是只含 voter/learner 的 Members。持久化的完整恢复证据是编码 chunks 加 `SnapshotManifest`，不是业务 Snapshot 本身。

`SnapshotManifest` 是 Runtime metadata 的版本化物理投影，包含 snapshotId、includedIndex/Term、membership、应用/事件执行 profile、幂等恢复状态描述、编码版本、各 chunk 长度/校验和及恢复必需的辅助边界。当前可发布捕获要求 `appliedIndex == logIndex == includedIndex`，恢复时由 includedIndex 重建并核对 appliedIndex，不为本次 API 变更新增 v1 物理字段或改变 family ID。逻辑字段以 [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md) 为准，物理字段见 [26](26-Supporting-Types.md)；不能从“当前最新配置”填充较早 capture。

## 2. 捕获算法

```text
reserve job/capture-memory/storage-return credits before capture
obtain immutable termAt/membershipAt evidence for candidate index through existing bounded ReplicaAgent handoff; defer if absent
StateAgent fixes finalized appliedIndex S with no pending apply finalization
StateMachine.capture() produces stable business Snapshot or fails
Runtime seals SnapshotMetadata(snapshotId, logIndex=S, termAt(S), appliedIndex=S,
                               membershipAt(S), execution/event profile, dedup view)
verify capture budget/ownership; enqueue SnapshotWorkRecord(Snapshot, metadata)
SnapshotAgent/Codec encode only that Snapshot, never live StateMachine state
StorageAgent stages encoded chunks and manifest, forces data, verifies, publishes anchor atomically
return publication/last-consumer completions; StateAgent closes Snapshot
```

同步 capture 不能执行网络或磁盘 I/O。默认小状态 copy 必须有最大 stateBytes 和实际延迟验收；大状态使用应用提供且验证过的 COW/MVCC。一个同步 Java callback 无法安全强制抢占，因此预算超限只允许失败/隔离或事前拒绝，不能启动线程去并发读取 live State。
`termAt(S)` 与 `membershipAt(S)` 来自 ReplicaAgent 已验证的不可变证据；StateAgent 不直接读取或修改其他 Agent 的可变共识状态。证据缺失、Group generation 改变或 S 不匹配时延后/废弃候选，不阻塞 Hot Path Agent，也不发布错位 metadata。

## 3. 引用释放

业务 Snapshot 的 `close()` 必须发生在最后 encoder/local persistence consumer 不再使用捕获内容之后。Archive 只持有已发布文件 artifact 的引用，不持有业务 Snapshot。因此 S3 慢不会无限 pin 业务快照内存。StateAgent 停止新 capture 后，通过有界异步 completion 等待或安全取消已有消费者，收到最后 completion 后在 owner 上逐个关闭 Snapshot，最后才 `StateMachine.close()` 释放业务状态。不得阻塞 Hot Path Agent 等待。失败初始化/恢复没有已发布 capture，仍须 close 已创建实例。

失败：candidate 不发布；保留前一个 anchor；encoder/cache lease 恰好释放一次；业务 Snapshot 在 StateAgent 所有权中恰好关闭一次。

## 4. SnapshotInstall 状态机

```text
RECEIVING → VERIFYING → FENCING → PUBLISHING → RESTORING → ACTIVE
     └──────────→ ABORTED / FAILED / QUARANTINED
```

```java
public InstallAdmission beginInstall(InstallSnapshotRequest request);
public ChunkReceipt acceptChunk(InstallId id, SnapshotChunk chunk);
public void onVerified(InstallId id, VerifiedSnapshot snapshot);
public void onPublished(InstallId id, PublishedSnapshot snapshot);
public void onStateRestored(InstallId id, long appliedIndex);
```

`InstallSnapshotRequest` 在此是已有安装起始**请求体**的名称，线上形态为 `Request<InstallSnapshotRequest>`。既有 wire 设计已为安装起始与 chunk 分配响应 type ID，必须保留其确实需要的确认，不额外增加网络往返；chunk 交付携带同一 installId/offset。chunk 确认只证明该片段被验证/接收，文件发布回执也不证明业务 State 已 restore。安装终态成功必须在 restore 与 Group generation 校验后产生。既有结果体的字段/语义还需在 [Codec 版本表](17-Codec-Compression.md)冻结并给出 golden bytes；不能靠 Java 重命名更改 type ID。

ReplicaAgent 管理 installId/term/Group generation；StorageAgent 管理临时文件。chunk 顺序/offset/重复内容/长度必须验证，未知 offset 不能随机覆盖。接收完整并验证前不触碰当前 State 与 recovery anchor。

## 5. 安装顺序

1. 校验当前 Leader term、source Group、协议版本与总量预算；stale snapshot 不覆盖更高已应用状态。
2. stage 所有 chunk，校验 manifest、profile、index/term/membership 和 checksum。
3. 取得 **Group fence**：停止新业务 Apply/Query，排空/终结旧 generation 的相关工作；旧 completion 不得作用于新 State。
4. StorageAgent 在有序日志 fence 下 publish snapshot/recovery anchor，保存不回退的 HardState；只有 snapshot 边界 term/index 与保留日志匹配才保留后缀，否则按恢复协议抛弃非 committed 冲突后缀。
5. Storage 将已验证 chunks 与 manifest 交给 Codec；Codec 校验 schema/profile 并解码成业务 Snapshot；StateAgent 在 fence 下调用 `StateMachine.restore(snapshot)`，随后关闭该 Snapshot。无法解码或 restore 时 Group 保持不可服务，不能把已发布 artifact 的失败伪装成 READY。
6. 同步 snapshot index、Core log boundary、State finalized appliedIndex、成员历史及 event/idempotency恢复边界；再激活 normal replication。

任意阶段更高 term 到达会中断旧 install 的后续 authority；已经原子发布的 durable artifact 仍可作为恢复输入，但是否继续服务须重新检查协议。不要把文件发布完成直接作为业务状态安装完成 ACK。

## 6. 验证

`SNAP-01` 业务 Snapshot 与 Runtime metadata/配置/幂等同一 S；`SNAP-02` encoder 不读 live State；`SNAP-03` manifest 发布各点 crash；`SNAP-04` stale artifact/错误 profile 拒绝；`SNAP-05` 旧 State completion 与 restore 交错；`SNAP-06` archive 失败不破坏本地 artifact；`SNAP-07` metadata 含 Joint 状态可恢复。
