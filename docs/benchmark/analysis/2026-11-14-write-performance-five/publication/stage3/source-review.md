# Stage 3 independent source review

Status: **PASS — static production-source review; no blocking defect identified in the reviewed scope.**

The review covers the Stage 3 working-tree production changes relative to `1fbfea2`, including the new `LogWriteBuffers` and `FileLogStorageOptions`, the seven changed Storage implementation files, and Server assembly changes in `HostedLogs`, `ServerAssembler` and `ServerReplicaFactory`. The source was reviewed while the implementation owner was completing validation. This reviewer did not run Gradle, tests, a build or a Benchmark; this document does not award a test or implementation acceptance PASS.

## Findings

| Area | Source evidence and reasoning | Assessment |
|---|---|---|
| Complete caller-batch validation | `FileLogStorage.append` validates every requested entry before calling `SegmentCatalog.append`. `replaceSuffix` validates its complete replacement before truncation. This retains null, index continuity, nondecreasing term and maximum-payload checks even when a later invalid entry would lie beyond the first chunk or physical batch. | PASS |
| Physical batch preflight | `LogSegment.append` checks every physical-batch entry's index and encoded length, with checked byte accumulation, before invoking the writer. Encoding does not discover an ordinary oversized entry only after earlier chunks have reached disk. Immutable `LogEntry` owns its payload and validates kind/index/term construction. | PASS |
| Chunk bounds | One record is at most 32,768 payload bytes plus 33 record bytes, so it fits the fixed 65,536-byte slot. The writer flushes a nonempty chunk before encoding a record that cannot fit, then writes the final chunk. The existing Catalog's 32-entry physical-batch limit and segment rotation decisions are unchanged. A maximum-size batch can still need 32 physical writes because two maximum-size records do not fit together. | PASS |
| Partial write discipline | Both data chunks and the metadata update loop require forward position progress and an unchanged limit after each `DurableFileIo.write` call. They continue until all bytes are consumed. A stalled or bounds-changing adapter fails explicitly rather than allowing force/publication of an incompletely consumed buffer. The default synchronous adapter remains unchanged. | PASS |
| Force and index publication | `ActiveSegmentWriter` performs all chunk writes, returns the buffer, reports written bytes, then invokes the original DATA force. `LogSegment` changes its index and logical end only after that call succeeds. There is still one DATA force per existing physical batch, not one per chunk and not one per whole cross-segment request. | PASS |
| Durable metadata boundary | `FileLogStorage.publish` still waits for journal publication before assigning its volatile immutable `metadata`. Journal publication writes the entire update, forces the journal, then replaces immutable `Cursor`. Recent-entry publication remains after durable metadata publication. No commit, Apply or local-durability condition moved. | PASS |
| Failure and recovery | Write/force failures release a borrowed lease through try-with-resources. Mutation failures still poison `FileLogStorage` rather than allowing subsequent writes to proceed from uncertain state. Existing authoritative journal recovery and uncommitted-tail cleanup remain unchanged; a buffer return proves only that the synchronous copy ended, not that force or recovery succeeded. | PASS |
| Pool capacity and waiter race | `outstanding` increments under the pool monitor before waiting and remains held through the lease. After the last lease returns, a blocked acquisition still contributes an obligation, so `close` cannot win between return and reacquisition. Early close throws without setting `closed` or clearing available buffers. Interrupted acquisition restores interruption, releases its obligation and reports explicit storage failure. | PASS |
| Pool locking and forward progress | Encoding and I/O run outside the pool monitor; one writer borrows at most one slot. No nested acquire or asynchronous operation must run on another worker before that lease can return. Exhaustion waits on the synchronous storage/recovery caller without allocating fallback buffers or silently rejecting accepted work. This review does not establish a bounded disk-completion time or pool-wait latency. | PASS |
| Pool ownership and close | `HostedLogs` owns four slots shared by both static and dynamic Group construction. Options-based logs borrow this pool and do not close it on normal close or construction failure. Legacy constructors retain a separately owned one-slot pool and close it with their lifetime. `HostedLogs.close` rejects outstanding pool obligations before closing retained logs; its caller still must establish existing storage-drain proof. Zero pool leases alone is not that proof because force happens after return. | PASS |
| Metadata scratch ownership | A journal owns one 52-byte scratch buffer. Its publisher is reached through the existing serialized FileLogStorage mutation owner; startup recovery/migration is unpublished construction work. No scratch buffer escapes into `Cursor`, `DurableLogMetadata` or cached log entries. Checkpoint replacement and the 4,096-record rollover remain unchanged. | PASS |
| On-disk compatibility | Record magic/version, field order, kind codes, big-endian encoding, payload contents and CRC32C input are unchanged. Target encoding accounts for heap slice array offset and record start; direct-buffer checksum input uses a bounded slice. Metadata update bytes and CRC cover the same 48-byte prefix before the 4-byte checksum. Caller byte order is restored. Guard and checkpoint codecs are unchanged. | PASS |
| API and architecture | Existing public FileLogStorage constructors remain. The additive immutable options object expresses borrowed ownership; pool construction is node-owned rather than static or ThreadLocal. No new executor, thread, per-Group maximum-batch buffer, Raft mode, wire field or persistent format is introduced. Core dependencies are unchanged. | PASS |

## Validation still required

The new test sources inspected contain cases for bounded pool reuse, waiter/close competition, interrupted waiters, idempotent lease return, unchanged record and metadata fixtures, heap/direct offsets, chunk sizes, data force order, partial writes, failures, shared-pool Group close and failed construction. Existing journal/recovery/crash fixtures remain relevant. **Reading those cases is not evidence that they passed.** The implementation owner must record executed results separately.

The following are explicit gate concerns, not identified production defects:

1. Exercise a multi-chunk or more-than-32-entry caller batch whose final entry is invalid, and assert no write/force from that request plus continued usability of the unchanged log. This verifies whole-request preflight through the public facade, beyond target-codec bounds checks.
2. Exercise the metadata scratch loop's partial-progress, stalled-progress and changed-limit failures, not only the data-chunk loop; confirm no in-memory metadata publication and correct recovery behavior.
3. Retain real rotation, journal checkpoint and recovery/crash checks at the final Stage 3 snapshot. A golden encoder fixture alone cannot prove force ordering or recovery publication.
4. Reconcile Server static/dynamic assembly and shutdown validation against the final diff. The pool's outstanding count protects buffer ownership; it intentionally does not replace Replica storage-drain proof.

## Performance and scope limits

The source removes per-record staging buffers from the normal data-write path and permits many small records to share a physical write. It does not eliminate every allocation: leases, CRC instances, existing batch lists and immutable metadata/cursor values remain. The shared buffers are fixed heap buffers, not a claim of direct-buffer zero-copy or zero GC. Native file writes, durability forces, recovery, segment rotation and shared worker capacity still contribute cost.

No latency, throughput, CPU or allocation improvement is established by this source review. In particular, fewer write calls for a small-record batch must not be reported as a measured whole-request speedup. Final Benchmark evidence remains separate.

## Reviewer actions

- Read-only inspection of the requested production diff, ownership/publication call paths, existing lifecycle gates and relevant test source.
- No production or test edits by this reviewer.
- Gradle, tests, build, Benchmark and runtime acceptance by this reviewer: **NOT RUN**.
- This review document is the only file written for this review task. The root task owner reconciles validation and commits the stage.
