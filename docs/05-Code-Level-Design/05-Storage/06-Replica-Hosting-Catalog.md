# Node-local Replica hosting catalog

`FileReplicaHostingCatalog` owns durable local authorization to construct a
Group Replica. It is separate from Raft Membership, log, and Snapshot state.
On the first start it imports configured local Groups; subsequent starts use
the catalog so an obsolete configuration cannot resurrect a removed Replica.
The catalog stores each Group's active/tombstoned state, typed StateMachine
requirement, and bootstrap Membership seed. Replayed Raft state supersedes
that seed before protocol admission.

The Java seed path uses `GroupMembership` with `StableMembership` and immutable
voter/learner sets. `HostingSeed.bootstrap()` preserves `configurationLogIndex`.
Joint startup input is rejected rather than flattened. This model refactor changes
no catalog bytes, format versions, enrollment rules or admission floors.

The version 1 `replica-hosting.data` image is located in the Node storage
directory. It begins with a four-byte magic, version, and record count. Each
sorted Group record contains its UTF-8 identifier, one-byte active and typed
flags, configuration index, and bounded Voter and Learner lists. A CRC32C
covers all preceding bytes. The whole image is limited to 8 MiB and 16,384
records. Invalid version, length, checksum, duplicate Group/Node, or missing
local Node fails startup explicitly. `AtomicStorageFile` writes and forces a
replacement image before publishing it in memory.

Creation persists active hosting before Replica assembly and recovery. Removal
requires stable Raft removal, or a trusted current Leader ReadIndex confirmation
when the former member cannot receive the final configuration. The lifecycle
owner first checks active Snapshot installation and accepted client work, then
forces a tombstone, stops and detaches the Replica, and purges its Group
directory. A crash after the tombstone leaves cleanup retryable. A later
explicit rehost purges any tombstoned storage before writing a new Learner
seed; that seed never directly changes actual Membership.

This catalog is a newly introduced persistent format. Existing deployments
without it are initialized from their configured local Groups once. Downgrade
to older binaries is unsupported after dynamic hosting because those binaries
do not understand tombstones.

## R3-S2.2 hosting v2 — approved for S1/S2 implementation

S2 adds a durable hosting version and last-mutation attribution for the
[governed lifecycle owner](../08-Runtime/08-Governed-Rebalance-Steps.md).
The v1 section above is the pre-S2 implementation baseline. Approval and current
implementation evidence are tracked in [the S1/S2 handoff](../12-Control-Plane/22-S1-S2-Implementation.md).
Approval alone does not establish that migration or recovery has been verified.

The v2 image retains the existing magic and CRC32C, with big-endian fields:
version=2, ClusterId and NodeId (uint32 length + UTF-8, each at most 1,024 bytes),
catalogEpoch (16-byte UUID), catalogRevision (nonnegative 64-bit integer),
record count, then the existing Group-sorted record bodies. Each record appends
a presence byte and, when present, `lastMutation`: authorityId, operationId,
stepId, issuerIncarnation (four 16-byte UUIDs), issuerSequence (positive 64-bit),
inputDigest (32 bytes), action (1=ENSURE, 2=DESTROY), effect
(1=HOSTED, 2=TOMBSTONED, 3=CLEANED), and publishedRevision (64-bit).
The original image bounds remain 8 MiB and 16,384 records; all fields and the
checksum must fit, or admission fails before publication. Space for required
completion evidence is reserved before accepting work.

`hostingVersion=(catalogEpoch,catalogRevision)` covers the whole Node catalog.
Every actual hosting state/attribution change increments revision; overflow
fails closed. Repeated inspection or returning an existing result does not
increment it. Identical membership/seed values after remove-and-rehost still
have a newer revision. Epoch is established once at explicit v2 initialization
or migration, preserved on normal restart, and never copied from business
Snapshots. New NodeAdminIncarnation is runtime identity, not a replacement for
this durable version.

Hosting state, version and lastMutation publish in the same atomic image.
Ensure publishes HOSTED with the associated step before assembly; readiness
requires successful normal recovery, not just that record. Destroy publishes
TOMBSTONED before detach/purge, then CLEANED after idempotent cleanup and a
second forced image. A restart completes already-authorized tombstone cleanup
and preserves its original provenance; it does not create a new Control action.
Intermediate records cannot claim full completion. Later accepted changes may
replace lastMutation; missing old attribution means UNKNOWN history, not
permission to execute an old command again.

An existing v1 image can migrate only during explicit governed-mode enablement,
with the Node's governance admission closed and old in-flight work reconciled.
Preserve all active/tombstoned records, assign the bound identities, a new epoch
and revision 1, and publish atomically; migrated records have no lastMutation.
New managed stores use explicit initialization. Reopening a used managed store
with a missing catalog is a failure, not permission to import stale static
configuration again. Restore/rollback is maintenance, not normal restart.
Old binaries reject v2; downgrade after activation is unsupported. S2 does not
change ElectionMetadata, CONFIGURATION log payloads or business Snapshot formats.

### Enrollment identity and exclusive local ownership

Implementation uses `replica-hosting.identity` to distinguish an explicitly
initialized catalog from a missing used catalog. Its big-endian v1 image is
magic `0x48524849`, version `1`, length-prefixed UTF-8 ClusterId and NodeId
(each at most 1,024 bytes), 16-byte authority UUID, 16-byte catalog epoch UUID,
and CRC32C over all preceding bytes; the image is bounded to 4 KiB.
The v2 catalog is forced before the identity marker. Missing identity can be
completed only under explicit initialization when an existing v2 image is still
revision 1 with no attributed mutation; it retains the existing seeds and epoch.
Once identity exists, a missing catalog fails even with initialization enabled.
The marker also rejects an unmanaged reopen and a different authority.

`governance-owner.lock` supplies a JDK FileLock for the same local Node directory.
The managed lifecycle holds it through protocol/I/O shutdown; a constructor or
partial-start failure must release it. This is local ownership, not Control HA
or protection against copied Node identities on separate disks. Metadata rollback
and removal of all identity evidence remain maintenance operations.

The file owner publishes an immutable `HostingCatalogImage`; its codec owns
v1/v2 validation, and `HostingCatalogEnrollment` owns identity and lease lifecycle.
The publication phase is an explicit small linear lifecycle; a separate State
class hierarchy would add forwarding without a distinct publication strategy.
A storage failure stops new publication. New managed Ensure refuses unowned
existing Group data; restart may finish already-authorized tombstones before
opening governance. Completion attribution is fixed-size and preflighted before
Start, so CLEANED publication cannot need more record space than TOMBSTONED.

### S2 genesis 与加入隔离持久化补充

尚未发布的 v2 每条记录在 seed 后、lastMutation 前增加 `genesisVerified:u8` 和 `admissionAfterConfigurationIndex:i64`。`-1` 表示原有副本；动态受管 Ensure 必须为非负配置索引。原始 seed 不再被当前成员集合覆盖，销毁及清理保留这两个字段。新初始化的受管 index-0 静态配置可标记可信；v1 导入默认不可信且 floor=-1，不能把历史上动态创建的 seed 误称 genesis。字段与 HOSTED 在同一强制落盘映像内发布，重启先恢复再开放投票。格式仍属开发中的 v2；不兼容本轮中间产物，拒绝解码，不猜测迁移。
