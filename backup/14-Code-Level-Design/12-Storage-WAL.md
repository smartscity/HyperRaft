# Storage / WAL：方法、写序和恢复证据

**模块：**`hyperraft-storage`，I/O 由 `runtime.storage.StorageAgent` 调用。依据：[StorageAgent](../08-thread-model/03-StorageAgent.md)、[Correctness](../../docs/10-Correctness.md)。**LLD 新增：**物理操作类型、日志 generation 与可恢复 CommitCheckpoint。

## 1. 存储端口

```java
public interface WalStore extends AutoCloseable {
    RecoveryImage recover(GroupId groupId);
    AppendReceipt append(GroupId groupId, long storageSequence,
                         long logGeneration, EncodedEntryBatch entries);
    void truncate(GroupId groupId, long firstRemovedIndex, long newGeneration);
    DurableLogPosition force(GroupId groupId, long throughStorageSequence);
    ReadReceipt read(GroupId groupId, long fromInclusive, long toInclusive,
                     StorageReadTarget target);
    @Override void close();
}
public interface HardStateStore {
    void persist(GroupId groupId, HardState hardState, long storageSequence);
}
public interface SnapshotStore {
    SnapshotWriteReceipt stage(SnapshotManifest manifest, SnapshotChunks chunks);
    PublishedSnapshot publishVerified(SnapshotWriteReceipt candidate);
}
```

这些是**允许阻塞的 storage implementation 方法**，只能由指定 Storage owner 调用。ReplicaAgent 看到的是异步工作/完成 record，不是这些接口。参数包含物理 encoded bytes 的类型属于 Codec/Storage，不进入 Core。

### 1.1 同步存储返回语义

`HardStateStore.persist` 正常返回即表示该代次 term/vote 已完成记录写入、必要 force 与原子发布的持久化边界；失败必须抛出/转换为明确Storage错误，不允许“提交到页缓存即返回成功”。Runtime只在StorageAgent返回对应generation的完成后解锁Vote/Term相关外部动作。

`SnapshotStore.stage` 返回的是候选artifact，不代表CURRENT已经指向它；`publishVerified` 成功才表示新恢复锚点可用。`WalStore.read` 返回有界数据与实际覆盖区间，缺失范围不能补零并伪造成功。各方法异常由StorageAgent转换成一次关联完成，原始异常不越过Agent边界直接回调业务。

## 2. 文件布局（本轮初始格式）

```text
<dataRoot>/<clusterId>/<nodeId>/groups/<encodedGroupId>/
  hard-state.a / hard-state.b          checksummed generations
  wal/segment-<firstIndex>-<generation>.wal
  snapshot/<snapshotId>/data.*
  snapshot/<snapshotId>/manifest
  snapshot/CURRENT                    published recovery anchor
  commit-checkpoint.a / commit-checkpoint.b
  events/event-<firstIndex>.journal
  sink-cursors/<encodedSinkId>.checkpoint
```

ID 必须经安全文件名编码，不能把用户字符串拼成任意路径。`force`、目录同步及原子替换必须由目标 OS/文件系统适配层验证。不能仅凭 Java `ATOMIC_MOVE` 字样推断断电后一定持久。

## 3. WAL 写入与完成

顺序：校验工作 generation/sequence → 必要 truncate fence → append 完整 framed record → force → 发布对应 completion。可一次 force 覆盖同一有序前缀多个请求，但每个 admitted work 必须获得一次终结，或由明确的范围 completion 精确核销其 credit。

`append()` 仅表示 bytes 写入到实现控制的缓存/页缓存；只有成功 force 后才能发 durable completion。失败结果包含精确 Group、operationSequence、generation、error code，不能把失败的 high-water 当作成功位置。

截断和替换用同一 owner 排序。旧 generation append 即使稍后完成，也不能抬高新 generation 的 durableIndex；在新 operation 被承认前完成文件级截断/新段发布的恢复协议。

## 4. CommitCheckpoint

```text
(groupId, logGeneration, committedIndex, termAtCommittedIndex,
 storageSequence, checkpointGeneration, checksum)
```

Core 先根据共识证明该前缀 committed，Runtime 才发 persist checkpoint。checkpoint 不能超过已 force 的日志前缀；双槽/代次校验用于识别 torn write。它是 crash-fault 模型下的本地恢复证据，不是可供不可信节点伪造的“密码学 quorum certificate”。

CommitCheckpoint 可批量异步滞后；SDK 成功并不等待额外每条 checkpoint fsync，因为 Raft 持久多数派已保证可恢复提交。重启仅按最后有效 checkpoint/snapshot 的安全边界本地 replay，更高的有效 WAL 后缀保留，待协议重新证明后继续 Apply。不能因为 checkpoint 落后就截掉它。

## 5. WAL 扫描规则

有完整验证边界的未完成末尾 record 可截断；中间损坏、落在已确认 committed 前缀中的缺口、索引/任期不匹配必须隔离。不能对所有 CRC 失败都截尾并声称恢复成功。文件 manifest 与目录残留的候选段区分“未发布”和“已发布”。

已发布 manifest 的 includedIndex/includedTerm 是压缩后的前缀锚点。初始化没有有效快照 artifact 时需要完整 genesis 历史。硬状态 term 不得因恢复旧 artifact 而回退。

## 6. 事件日志与空间门禁

EventJournal 与 cursor checkpoint 是独立物理记录 family，但同样由 StorageAgent 持有文件。新的 State→Storage event-finalize 通道在 [26](26-Supporting-Types.md) 定义，复用全节点存储 credit 预算而非新增无界队列。

首版不实现生产自动 WAL/Snapshot/Event GC。磁盘达到预留容量阈值时停止新 Command admission，同时保留已接受工作、HardState 和必要完成的预留空间。有限磁盘不能被描述为下游无限离线仍无限可写。

## 7. 测试

`WAL-01` force 失败不发 durable success；`WAL-02` 每个 frame 字节边界 torn-write；`WAL-03` checkpoint ahead-of-WAL 拒绝；`WAL-04` 截断/替换各点 crash；`WAL-05` checkpoint 滞后恢复不丢未提交 tail；`WAL-06` group-commit completion 不重复/不漏；`WAL-07` 文件系统 publish 顺序故障注入。
