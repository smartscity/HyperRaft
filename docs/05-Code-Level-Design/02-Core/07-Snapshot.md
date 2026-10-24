# Snapshot

## Purpose

`Snapshot` identifies a Group consistency checkpoint at a completed apply position.
It is the existing immutable Core metadata object, not a storage resource or a
second copy of application state.

## Ownership

A physical checkpoint belongs to a local Replica on one Node. GroupId identifies
the logical state domain; it does not make Group a physical Snapshot owner.
`SnapshotService` assembles Node-local capture entries; `SnapshotGroup` owns one
local Replica's pending capture. `SnapshotStorage` uses the NodeId/GroupId directory.
No new Snapshot manager or domain entity is required.

## Data structure and usage

| Value | Fields / meaning |
|---|---|
| Core `Snapshot` | `SnapshotId`, `GroupId`, `lastIncludedIndex`, `lastIncludedTerm` |
| Storage `SnapshotDescriptor` | Snapshot, payload length, `GroupMembership` at the included index |
| Application `SnapshotImage` | Immutable, streamable application-owned checkpoint bytes |

SnapshotId is the lowercase SHA-256 payload digest. It is not a globally unique
Replica identifier: different replicas with identical bytes may have the same digest.
Physical ownership and isolation come from the Node/Group storage namespace.
`lastIncludedIndex` is completed apply, never merely commit; its term is the log term
there. `configurationLogIndex` may be older because configuration entries can already
be compacted. Manifest versions and validation belong to
[Snapshot Storage](../05-Storage/03-Snapshot.md).

## Lifecycle

`SnapshotStateMachine.capture()` runs on the Replica's assigned shared State stripe
and returns an immutable image. A bounded shared storage worker writes/forces/verifies
it, publishes the Snapshot, updates the local membership baseline, then compacts the
log. The image closes on success, save failure or worker rejection.

Install stages ordered bounded chunks into a temporary local generation. Complete
payload verification and checkpoint-membership validation precede publication, freeze,
log-boundary reconciliation and business
restore. `readSnapshot` prepares an image off the stripe; `restore` installs it on the
stripe, serialized with apply/query. Transfer failures clean temporary resources and
can retry. Failures after activation begins fail the Replica; restart uses durable
Snapshot/log evidence. Terminal success follows activation, then tail replication resumes.

A higher term invalidates an unpublished RECEIVING session. After its pending storage
operation drains, the shared storage worker closes the temporary generation and the
Replica owner releases the session, allowing the new Leader's ordinary replication.
Published activation continues through restore; it cannot abandon a frozen State stripe.
Normal replacement, retry and terminal cleanup run on the shared storage worker.
Shutdown waits for accepted I/O and submitted State work before releasing resources;
an image prepared after shutdown begins is still owned and released by the session.
Likewise, the Leader transfer session owns its pinned reader as soon as selection
returns, even if shutdown has already detached that transfer. Accepted chunk reads
drain before reader release; old-term ACKs cannot advance replication progress.
Shutdown can leave a published generation for startup recovery without sending success.

Removing a hosted Replica stops admission, drains accepted capture/install work,
releases readers/images and lets the hosting owner purge its local Group directory.
Published generations survive process restart until superseded or explicitly purged.

## Invariants

- Node/Group namespaces isolate same-Group replicas and multiple Groups on a Node.
- Membership at the checkpoint is preserved; its configuration index cannot exceed included index.
  Matching local membership evidence is checked before install publication or startup compaction.
  A legacy manifest cannot silently erase a retained configuration entry.
- Publication precedes compaction. These are ordered durable operations, not one filesystem transaction.
- Restart reconciles a published Snapshot with the log; matching suffix survives and committed conflict fails closed.
- After recovery/install, local `appliedIndex <= commitIndex <= lastIndex`; apply resumes after the included index.
- Capture/restore never mix mutable application state across replicas, even on shared threads.
- Legacy manifest compatibility and existing durability/ACK rules are unchanged.

## Related Flow

[Capture](../../06-Core-Flows/12-Snapshot-Capture-Flow.md),
[install and catch-up](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md),
[local recovery](../../06-Core-Flows/02-Local-Recovery-Flow.md),
[Runtime ownership](../08-Runtime/04-Snapshot-Sink-Recovery.md).
