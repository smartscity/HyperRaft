# Snapshot Storage

## Purpose and ownership

`SnapshotStorage` is a local-Replica-bound port, keyed by GroupId within a Node. Its local file adapter owns the
`ReplicaStorageDirectory` namespace and exposes: validated latest descriptor,
streaming save from `SnapshotImage`, bounded sequential chunk read, streaming
restore input, and one temporary incoming install writer. The descriptor pairs
the Core `Snapshot` with its payload length. Runtime owns capture/install policy;
Storage owns bytes, validation, and durable publication.

## Usage and persisted schema

Format version 1 uses a payload file and a binary manifest containing magic,
version, Group identity, lastIncludedIndex, lastIncludedTerm, payload length,
SHA-256 payload digest (`SnapshotId`), and CRC32 of all preceding manifest
bytes. Unknown versions, identity mismatches, truncation, and either checksum
failure are typed corruption failures. No Java serialization is used.

Version 2 retains these fields and appends `configurationLogIndex`, a bounded
configuration payload length and `ConfigurationCodec` bytes before the manifest
CRC. It preserves Stable/Joint voter and learner sets at the included index.
The current reader supports v1/v2; new captures with membership write v2. Legacy
v1 has no membership field. Runtime rejects it before reconciliation when matching
retained configuration entries would otherwise be lost; live installation also checks
the complete known local baseline. Storage validates bytes, while Runtime owns this
Snapshot/log semantic comparison.
No byte layout or version changes in this refactor.

## Lifecycle and invariants

The adapter writes a unique temporary generation under the local Replica directory,
forces payload and manifest, validates them, atomically publishes a small
checksummed current-pointer file, and forces the parent directory. A crash
leaves either the previous or new valid generation visible; temporary or
unreferenced generations have no authority. Only after publication may Runtime
compact the corresponding log prefix. During installation, chunks are written
to a temporary generation in offset order; complete validation and publication
precede StateMachine activation and success ACK.

Durable log metadata owns its own compacted index/term boundary. A published snapshot
with an older log boundary is reconciled on restart after Runtime validates matching
retained membership evidence: matching suffix is retained;
conflicting uncommitted suffix is removed; conflicting committed evidence fails
recovery. This ordering covers a crash after snapshot publication and before
log compaction or installation reconciliation.
Graceful shutdown can leave the same boundary when publication finishes after
Replica admission stops. Runtime drains that I/O before releasing resources;
it neither deletes the published checkpoint nor treats a missing live ACK as
evidence that publication did not happen. Recovery uses the same reconciliation.

The namespace is `ReplicaStorageDirectory.at(root, nodeId, groupId)/snapshots`.
Publishing one Replica's checkpoint never replaces another Replica's current pointer.
An open reader holds its own channel until close; publishing a newer generation does
not invalidate that channel on the supported filesystem. Interrupted staging is
non-authoritative; normal failure/close removes it. Cleanup is best effort after an
I/O error and unreferenced crash leftovers are not a recovery source. There is no
claim of a new background garbage collector in this task.

## Related Flow

[Capture](../../06-Core-Flows/12-Snapshot-Capture-Flow.md),
[install](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md),
[membership reconstruction](../02-Core/03-Membership.md).
