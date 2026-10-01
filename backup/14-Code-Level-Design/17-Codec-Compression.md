# Codec / Compression：语义与物理格式

**依据：**[Compression](../compression/01-Compression-Design.md)、[Threading](../08-thread-model/10-Compression-Threading.md)。模块 `hyperraft-codec`，Core 不依赖 Codec。

## 1. 接口

```java
public interface CompressionCodec {
    CompressionType type();
    int maxCompressedLength(int sourceLength);
    int compress(ByteBuffer source, ByteBuffer destination);
    int decompress(ByteBuffer source, ByteBuffer destination, int expectedLength);
}
public final class ApplicationCodecRegistry {
    public ApplicationCodec<?> resolve(int typeId, int schemaVersion);
    public void freeze(ExecutionProfile profile);
}
public interface ApplicationCodec<T> {
    int typeId();
    int schemaVersion();
    int encodedLength(T value);
    void encode(T value, EncodingOutput output);
    T decode(DecodingInput input);
}
```

ByteBuffer 只在物理 codec/storage/transport 的边界使用，不进入业务 Command、GroupMembership 或 Core 协议决策。编码 registry 在启动冻结，热路径不用 class-name 反射查找。

Snapshot 路径复用已注册且随 Group execution profile 冻结的业务 Codec：SnapshotAgent 在后台把业务 `Snapshot` 编成有界 chunks，恢复时 Codec 先校验 manifest/schema/profile 再解码出业务 `Snapshot`。Raft 的 logIndex、term、appliedIndex、snapshotId 由 Runtime metadata/物理 manifest 处理，不能写入业务 Snapshot 或由业务解码器提供。若该 Group 缺少与历史快照兼容的 Snapshot 具体类型编解码绑定，恢复拒绝服务；注册映射与 golden bytes 必须在实现前冻结，不从 Java 类名/注册顺序猜测。

## 2. 实现选择

必需 `NoneCompressionCodec`，首版可选 `Lz4CompressionCodec`；GZIP 只预留稳定 type ID，遇到未实现算法显式 UNSUPPORTED，不在 hot path 回退实现。API 返回写入长度；源使用只读 slice，调用不改变原始 source 的 position/limit；成功时 destination.position 前进返回的字节数，limit 不变。异常时输出为无效候选且不得发布，调用者丢弃/复位独占 slice；不同算法不得另定语义。

## 3. v1 物理 framing（LLD 新增）

所有 record family 使用固定前导头加有界 family header，字节序 **little-endian**。

| Offset | 字段 | 宽度 |
|---:|---|---:|
| 0 | magic | u32 |
| 4 | formatVersion | u16 |
| 6 | family | u8 |
| 7 | flags | u8 |
| 8 | headerLength，含固定头和未压缩 family header | u16 |
| 10 | compressionType | u16 |
| 12 | encodedPayloadLength | u32 |
| 16 | decodedPayloadLength | u32 |
| 20 | checksum，CRC32C | u32 |
| 24 | schemaVersion | u32 |
| 28 | reserved，必须为 0 | u32 |

checksum 覆盖固定头（checksum 字段按 0）+ family header + encoded payload。CRC 是损坏检测，不是鉴权。总长度使用溢出检查，32 字节前导头不是允许任意分配的指令。

family header 按 family 固定 schema 顺序编码身份、相关 ID、index/term；routing 所需部分不压缩。String 使用显式 byte-length 前缀及 UTF-8，不用 Java modified UTF-8/对象序列化。member sets 以稳定 NodeId 顺序编码；原始 HashSet iteration 顺序不可形成持久化字节。

family/message IDs 在本节统一列出；EntryKind 语义编号引用 [Raft Protocol](../../docs/09-Raft-Protocol.md)。Java enum.ordinal() 不能直接作为持久 ID。新格式必须有 version 与 decoder policy，不自动“尽力解码”未知记录。

### 3.1 格式标识与 family header

**版本边界：**既有 v1 设计的 magic 原始字节为 `48 52 46 31`（ASCII `HRF1`），little-endian 整数为 `0x31465248`；formatVersion=1，flags 必须为 0。下面原有 family/type/schema ID **保持不变**。统一逻辑 Header 不改变 v1 的任何字段偏移或含义；新增公共 scope/party/诊断扩展使用 formatVersion=2 的 message-family header。WAL、snapshot、event、cursor、HardState 等持久 family 仍写 v1，绝不机械嵌入网络 Header。v2 只为 PEER_MESSAGE / CLIENT_MESSAGE 启用，其他 family 的 v2 编码一律拒绝。接收方在解码固定头时按明确支持的版本分派，不把 v2 字节按 v1 解读；未知 family/type/version 返回 UNSUPPORTED。当前仓库无已实现 Codec，兼容性属于设计验收，不能报告为已验证互操作。

| Family ID | Family | 有序 family header（固定头之后） |
|---:|---|---|
| 1 | PEER_MESSAGE | v1: messageType:u16, clusterId:string, groupId:string, sourceNodeId:string, targetNodeId:string, senderIncarnation:string, exchangeId:u64 |
| 2 | CLIENT_MESSAGE | v1: messageType:u16, clusterId:string, groupId:string, clientSessionId:string, sessionGeneration:u64, requestId:u64, attemptId:u32, remainingBudgetMicros:u64 |
| 3 | WAL_ENTRY | groupId:string, logGeneration:u64, storageSequence:u64, index:u64, term:u64, entryKind:u16 |
| 4 | SNAPSHOT_MANIFEST | groupId:string, snapshotId:string, includedIndex:u64, includedTerm:u64 |
| 5 | SNAPSHOT_CHUNK | groupId:string, snapshotId:string, chunkNumber:u32, offset:u64 |
| 6 | EVENT_BATCH | groupId:string, logIndex:u64, eventCount:u32, executionProfileId:string |
| 7 | CURSOR_CHECKPOINT | groupId:string, sinkId:string, registrationVersion:u64, checkpointGeneration:u64 |
| 8 | HARD_STATE | groupId:string, storageSequence:u64, checkpointGeneration:u64 |
| 9 | COMMIT_CHECKPOINT | groupId:string, logGeneration:u64, storageSequence:u64, checkpointGeneration:u64 |

The retained `EVENT_BATCH` family name and `eventCount` field are physical compatibility names. Under automatic Runtime output, `eventCount` is `1` for a newly and successfully applied Command, or `0` for an entry without output. No business event list or business publisher is encoded. The record body contains the versioned original Command-derived output, and the persisted EventProfile fixes that interpretation for historical replay.

string 为 `byteLength:u16 + UTF-8 bytes`，本表身份仍受128-byte identity上限；不允许空必填身份。u64 在 Java 21 首版仅接受 `[0, Long.MAX_VALUE]`，负数拒绝。nullable 值编码先写 presence:u8（0/1），再写值；集合写 count:u32 后逐项编码并受配置上限校验。**v1** headerLength 必须恰好对应该 family 的完整 header，不把未识别尾部当作自由扩展。

**v2 message header（只属于 family 1/2）：**固定前导头沿用 32 字节布局，但 `formatVersion=2`。family header 顺序为 `messageType:u16, scopeKind:u8, clusterId:string, [groupId:string if Group], sourceKind:u8, sourceId:string, targetKind:u8, targetId:string, sessionGeneration:u64, requestId:u64, attemptId:u32, remainingBudgetMicros:u64, extensionsLength:u16, extensions:bytes`。`scopeKind` 为 Group=1/Cluster=2；party kind 为 Peer=1/Client=2。Peer family 只允许 Peer→Peer；Client family 允许 Client→Peer 的请求与 Peer→Client 的响应。`requestId` 在 `(source, sessionGeneration)` 内唯一；`attemptId` 只用于客户端尝试。响应必须回显 scope/requestId/sessionGeneration 并交换 source/target；Codec 还把实际连接身份交给 Runtime 验证。Leader term、electionId/phase、日志前缀/ReadIndex barrier 留在 body 或已验证 pending context。对端无 Group 的集群级请求用 Cluster scope；不伪造 GroupId。

`extensions` 是总长至多 256 字节的有序 TLV 区，每项 `id:u16, length:u16, bytes`，id 升序且不可重复。id 的高位 1 表示接收方不认识也必须拒绝的 required extension；高位 0 的未知 optional extension 可按长度跳过。已定义诊断 trace/span ID 仅用于相关性，不用于身份、鉴权、canonical digest、状态机或持久化。解析时先校验 headerLength、extension 总长与每项长度/顺序，再读取 payload；任何越界、重复、未知 required 或身份组合错误均拒绝且不按声明长度先分配。身份值限制与既有表相同。v2 字段需要新 golden-byte 向量；不能把本设计误称已与 v1 字节兼容。

| Peer messageType | 稳定 ID | payload 字段来源 |
|---|---:|---|
| APPEND_REQUEST / APPEND_RESPONSE | 1 / 2 | [Replication](../07-Data-Structures/consensus/17-Replication.md) / [ReplicationResult](../07-Data-Structures/consensus/18-ReplicationResult.md)；既有 wire ID 保持，v2 Header.requestId 关联 pending exchange |
| VOTE_REQUEST / VOTE_RESPONSE | 3 / 4 | [Vote/VoteResult](../07-Data-Structures/consensus/19-Vote.md)；既有 wire ID 保持 |
| PRE_VOTE_REQUEST / PRE_VOTE_RESPONSE | 5 / 6 | PreVote/PreVoteResult 的 proposed/current term 与 electionId/phase；既有 wire ID 保持 |
| TIMEOUT_NOW | 7 | [07](07-Membership-Transfer-Algorithm.md) 的已验证 transfer context |
| READ_CONFIRM_REQUEST / READ_CONFIRM_RESPONSE | 8 / 9 | `Request<ReadProbe>` / `Response<ReadConfirmation>`；[08](08-ReadIndex-Batching.md) 的 sealed barrier context |
| SNAPSHOT_INSTALL_REQUEST / SNAPSHOT_INSTALL_RESPONSE | 10 / 11 | [13](13-Snapshot-Install.md) 的 installId、manifest digest、状态 |
| SNAPSHOT_INSTALL_CHUNK / SNAPSHOT_CHUNK_RESPONSE | 12 / 13 | installId、chunk位置、校验值、确认范围 |

Client messageType：SUBMIT=1、QUERY=2、RESULT=3、FAILURE=4、GROUP_DISCOVERY=5、CONTROL_REQUEST=6、CONTROL_RESULT=7。0和未分配值保留；控制请求体仅允许已注册具体命令的 tagged union，不引入通用任意 Object/Action。

请求中的 profile/type/version 由 payload 所属 schema 显式编码，不能用固定头中的 schemaVersion 替代一批内每条 Command/Event 的各自版本。逻辑 `api.message.Header` 提供 Group/correlation，Raft body 保留协议 authority 所需 term/leaderId/candidateId；Runtime 必须验证 body 身份与已认证 Header/连接一致，不保留两份可冲突的权威来源。

**Codec 实现分层：**SnapshotManifest 是 `codec.storage` 的不可变物理 schema 值，Storage消费它，避免 Codec 反向引用 storage 包。EventRecordCodec 只接受 Runtime 指派的 EventPosition 与原 Command 派生编码字节；CursorCheckpoint 编码只接受 primitive identity/position/generation 的物理投影，不能引用 `sink.runtime.SinkCursor`。Runtime负责投影转换。待编码集合或 payload 超限时在修改目标buffer前失败；绝不先分配声明的巨型长度。

每种 message 的 canonical payload 顺序以被引用逻辑字段表的声明顺序为准，nested value 递归使用同一规则；实现首个编码器时必须提交对应 golden-byte 测试向量与版本号。此处冻结格式，不声称已有跨语言互操作实现。

## 4. 有界解码

```text
validate fixed header and supported format
→ verify integer lengths / configured family limit
→ validate family header and cluster/group namespace
→ validate CRC on encoded bytes
→ require supported compression + allowed decoded size
→ acquire bounded output lease
→ decompress exactly expectedLength, reject mismatch/trailing malformed data
→ decode semantic fields and enforce invariants
```

frame、batch、snapshot chunk 的大小由 `CodecLimits` 在启动冻结；不能在压缩后绕过未压缩 payload 上限。编码错误若发生在 client admission 前是 INVALID_REQUEST；若已提交历史数据无法被选定 profile 解码，则 Group 不可恢复/隔离。

## 5. 热路径 vs 冷路径

Wire 压缩按阈值与最大 inline block 控制，实际参数由 compression/thread profile 提供。体积小或压缩无收益时选择 NONE。Snapshot/Archive 使用 chunk 级 codec，避免把整个 artifact 一次载入堆内存。

Runtime 输出 payload 使用原已提交 Command 的持久化 typeId/schemaVersion 和编码字节；Java 类重命名不改变历史 type ID。升级不能用新 codec 重新解释旧 Command/输出；启动兼容性检查在开放 Group 前完成。

### 5.1 自动输出类型与 wire typeId

`EventEnvelope.commandType` 是原 Command 的稳定类型名；`ApplicationCodec` 的整数 typeId 是紧凑编码标识，两者由持久化 ExecutionProfile 中的双向唯一映射绑定。每个版本映射不得重复；解码后恢复原 Command 类型名，不能把 typeId 当作 Java class name，也不能重启后按注册顺序重新分配。输出字节来自已冻结 Command 编码，不存在第二套业务事件 codec。

## 6. 测试

`CODEC-01` golden bytes/roundtrip；`CODEC-02` 任意截断和长度溢出；`CODEC-03` CRC/header篡改；`CODEC-04` NONE/LZ4 等价 decode；`CODEC-05` 不支持 GZIP fail closed；`CODEC-06` HashSet 重排编码一致；`CODEC-07` 旧 schema 按注册兼容策略；`CODEC-08` 解压后超长不分配无界内存。
