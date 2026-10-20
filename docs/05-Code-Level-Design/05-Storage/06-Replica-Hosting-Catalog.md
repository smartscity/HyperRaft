# Node-local Replica hosting catalog

`FileReplicaHostingCatalog` owns durable local authorization to construct a
Group Replica. It is separate from Raft Membership, log, and Snapshot state.
On the first start it imports configured local Groups; subsequent starts use
the catalog so an obsolete configuration cannot resurrect a removed Replica.
The catalog stores each Group's active/tombstoned state, typed StateMachine
requirement, and bootstrap Membership seed. Replayed Raft state supersedes
that seed before protocol admission.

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

## R3-S2.2 hosting v2 proposal — IN_REVIEW, not implemented

S2 adds a durable hosting version and last-mutation attribution for the
[governed lifecycle owner](../08-Runtime/08-Governed-Rebalance-Steps.md).
The v1 section above remains the implementation baseline. This is an explicit
on-disk compatibility proposal, not an existing capability.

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
