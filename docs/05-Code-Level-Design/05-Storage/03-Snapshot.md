# Snapshot Storage

`SnapshotStorage` is a Group-bound port. Its local file adapter owns the
`ReplicaStorageDirectory` namespace and exposes: validated latest descriptor,
streaming save from `SnapshotImage`, bounded sequential chunk read, streaming
restore input, and one temporary incoming install writer. The descriptor pairs
the Core `Snapshot` with its payload length. Runtime owns capture/install policy;
Storage owns bytes, validation, and durable publication.

Format version 1 uses a payload file and a binary manifest containing magic,
version, Group identity, lastIncludedIndex, lastIncludedTerm, payload length,
SHA-256 payload digest (`SnapshotId`), and CRC32 of all preceding manifest
bytes. Unknown versions, identity mismatches, truncation, and either checksum
failure are typed corruption failures. No Java serialization is used.

The adapter writes a unique temporary generation under the Group directory,
forces payload and manifest, validates them, atomically publishes a small
checksummed current-pointer file, and forces the parent directory. A crash
leaves either the previous or new valid generation visible; temporary or
unreferenced generations have no authority. Only after publication may Runtime
compact the corresponding log prefix. During installation, chunks are written
to a temporary generation in offset order; complete validation and publication
precede StateMachine activation and success ACK.

Durable log metadata owns its own compacted index/term boundary. A published snapshot
with an older log boundary is reconciled on restart: matching suffix is retained;
conflicting uncommitted suffix is removed; conflicting committed evidence fails
recovery. This ordering covers a crash after snapshot publication and before
log compaction or installation reconciliation.
