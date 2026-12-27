# Experimental publication journal

## Scope and ownership

This design concerns a fresh replica opted in with
`-Dhyperraft.experimental.journalV2=true`. The
default [v1 storage format](07-Segmented-Log-Format.md), legacy readers and
the `LogStorage` contract stay unchanged. V2 requires its own compatibility
decision under [C-04](../../engineering/v1.0-Architecture-Freeze-Review.md).
There is no online conversion or in-place downgrade. A v1 reader rejects the
size and format of `log.meta` before recovering any segment. The directory
owner first publishes a `segments/.journal-v2` guard containing `HRJ2`.
Even a v1 reader rejects this nonempty segment directory when metadata
is missing. Guarded replicas require the opt-in on restart. An incomplete
creation with a guard but no journal requires explicit repair.

Provision a durable root before starting the server. On creation and reopen,
force both the node directory and the configured root so the replica and
node directory entries survive. A missing journal in a nonempty replica
directory cannot be initialized as a new v2 log. Existing v1 and legacy
logs retain their own recovery paths.

`FileLogStorage` serializes mutations on the existing storage executor. It
owns the read view, checkpoint scheduling, destructive fences and failed
replica lifecycle. `PublicationJournal` owns the active file generation and
publishes one already qualified change at a time. It has no consensus logic,
timer, queue or worker. Immutable header, high-water descriptor and frame
values own their encoding and checks. The existing `DurableFileIo` adapter
and `AtomicStorageFile` handle writes and durable replacement. A second SPI
or a new state hierarchy would duplicate these responsibilities.

## V2 layout

All integers are big-endian. All CRCs use CRC32C over preceding bytes of
the corresponding page or frame. Pages are 4096 bytes, zero padded before
their final four-byte checksum. Spacing separates writes without assuming
atomic sectors or any particular physical block size.

| Offset | Contents in order |
| --- | --- |
| 0 | HRPJ magic, version 2, positive generation (64 bits), checkpoint boundary index, boundary term, last index and commit index (each 64 bits) |
| 4096, 8192 | HRPS magic, version 2, generation, slot number, sequence, absolute end offset, last index and commit index |
| 12288 onward | HRPF magic, version 2, generation, sequence, total frame bytes, record count, last index, commit index, v1 HRRC records, frame CRC |

Magic, version, slot number, sequence, offset, lengths, counts and CRCs
are 32 bits. Generation and all Raft indexes and terms are 64 bits. The
tail is bounded by 1 MiB including frame overhead, 8192 records and 8192
frames including commit-only advances. Both descriptors initially name
sequence zero at the end of the pages. Sequence one goes to slot one,
then the slots alternate. After initialization both descriptors must agree
with adjacent points of the same validated history. No damaged descriptor
can be skipped in favor of the other.

## Publication and recovery

Append a complete frame at the previous end, update its descriptor and
force the same channel with metadata enabled. Publish the new in-memory
bound only after success. The force is counted once as DATA for a frame
with entries or METADATA for an isolated commit. No valid suffix implies
commitment without an explicit committed bound. A commit-only frame must
advance that bound. The caller supplies qualified progress before encoding.
An operation requiring sampling **after** record force needs a separate
publication path. Any failed mutation requires reopening the replica.

Opening validates the checkpoint, both descriptors and every referenced
frame and record before removing any unpublished suffix. Validate lengths
before allocation, consecutive sequence and index, nondecreasing terms and
commit progress. The directory owner compares the first recovered entry's
term with the last checkpointed segment term when one exists. Re-force a
nonempty recovered journal before returning it, including the case where a
previous process left a complete publication only in the page cache.
Force the parent directory on every successful open. Even an empty generation
may come from a checkpoint rename that the previous process had not finished
forcing before it stopped.

An intact descriptor pair with bytes beyond the selected end permits removal
of those orphan bytes. Torn descriptors, conflicting generations, a short
referenced file or a damaged published record fail closed. Two writes and
one force cannot guarantee that an interrupted update always leaves a
readable replica. Repair may be necessary even for an unacknowledged write.
Checksums do not detect wholesale rollback to an older valid file.

At a checkpoint, first force all referenced segment bytes. Replace
`log.meta` atomically with a fresh generation containing only the new
checkpoint and the initial descriptors. Force the parent directory before
retiring the in-memory tail. If the old generation survives, its checkpoint
still bounds the segments and its journal retains the accepted suffix.
Before any destructive truncation, snapshot replacement or prefix cleanup,
the storage owner must durably publish the applicable logical fence.

## In-memory preparation for single-segment checkpoints

For a fresh generation, the serialized V2 layout keeps an optional
`CheckpointImage`. Each validated frame contributes only its complete
encoded HRRC records to private 64 KiB pages before channel I/O. Its
maximum page budget is the 1 MiB journal byte limit per active log. This
copy is disposable. The writer cannot use it as evidence of publication
or durability. A failed mutation still requires recovery.

Only a complete image matching the tail's first index, last index and
record count and fitting one segment may use the prepared writer.
Otherwise the catalog packs records as before. Nonempty recovered tails
use ordinary packing until a new generation. Page boundaries may split
records within one segment. Both paths force the segment before publishing
offsets and retain the same durable generation handoff. The image has no
reference to a live file or borrowed buffer and is dropped on handoff.
