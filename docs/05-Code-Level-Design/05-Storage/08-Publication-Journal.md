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
advance that bound. For a Leader append at publication, encode immutable payloads first.
Sample the owner-qualified prefix once, bounded by the previously durable
last index. Seal the frame header and CRC before issuing either write.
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

Each frame contributes relative offsets and terms while it is still
small. The optional `CheckpointIndex` holds at most 8,192 pairs of a
32-bit offset and 64-bit term, or 96 KiB of primitive payload. Above
14 pages the image drops that index before allocating another page.
The combined retained primitive payload fits 1 MiB. This excludes JVM
object overhead, temporary buffers and the existing segment read index.
Large generations use the original record scan after force.

The serialized owner streams up to 16 pages through one channel,
resuming each short write from its actual position. It does not gather
a vector of temporary direct buffers. No progress or a mismatched end
fails the write. Custom adapters still see individual pages. After the segment and any new directory entry are forced, the
segment reserves space once, rebases offsets against the actual write
position and copies the terms. A volatile count exposes the entire
prepared prefix. Readers check count before selecting the backing array.
The attachment uses normal indexing. The journal still owns visibility
of the complete generation and its commit index.

Only a complete image matching the tail's first index, last index and
record count and fitting one segment may use the prepared writer.
Otherwise the catalog packs records as before. Nonempty recovered tails
use ordinary packing until a new generation. Page boundaries may split
records within one segment. Both paths force the segment before publishing
offsets and retain the same durable generation handoff. The image has no
reference to a live file or borrowed buffer and is dropped on handoff.

## Full journal handoff

A capacity miss transfers the old suffix and the triggering append to the
segment catalog together. A contiguous prepared suffix with enough segment
space writes its image and the incoming records to one channel. A new
file forces header and data together with metadata enabled and then forces
the segment directory. An existing segment forces the extension before
updating its offsets. Recovered, oversized or split runs use ordinary
packing. No additional image or pending I/O owner is created.

The storage worker samples the eligible old prefix once after this segment
force. The caller can instead supply fixed bounds from an accepted follower
decision. A commit-only overflow adds no records and advances its explicit
bound with the checkpoint. In each case the existing atomic replacement
publishes a fresh generation with both initial descriptors. Only after the
directory force can new Raft bounds be exposed. The old journal authorizes
no extension on recovery if replacement never took effect. An error at
parent-directory sync has unknown outcome and requires reopen. The worker
cannot acknowledge or retry it. Destructive operations retain their own
separate fences. The bytes, descriptor rules and capacity limits are unchanged.


## First file reservation

A fresh image with a complete 64 KiB page can reserve the first file on
the next ordinary append if the segment can hold the maximum journal
payload and no segment is active. The catalog creates a zero-length file
at the next base above the checkpoint. A reservation holds no channel,
contributes no bytes to the read index, and confers no durability.
A missing file, a symlink, unexpected content or failure to write the
complete header stops the writer. The application must reopen after a
failed mutation. A reserved file is never silently replaced.

Rollover and explicit checkpoint both consume the reservation, including
a checkpoint before destructive operations. The existing split path
can first seal a reserved prefix and then pack the incoming records.
The forced header, all segment data and the parent directory still
precede the authoritative journal replacement. Recovery uses the
preexisting orphan rule to remove a reserved name above the last
checkpoint index. Recovered nonempty suffixes use ordinary packing.
No new persistent file type or asynchronous writer is introduced.
