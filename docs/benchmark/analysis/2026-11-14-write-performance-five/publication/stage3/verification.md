# Stage 3 C1: bounded storage encoding verification

Scope: reuse bounded heap targets for segment records and journal updates; combine records into write chunks without changing persistent bytes or any existing force boundary. This is correctness/build evidence, not a timed performance result.

## Ownership and design review

- `LogWriteBuffers` owns fixed capacity, waiting acquisitions and exclusive leases. Server `HostedLogs` owns four 64 KiB slots shared by static and dynamic Groups. Legacy FileLogStorage constructors own one slot; the additive immutable FileLogStorageOptions constructor borrows its caller's pool.
- Acquisitions are counted before waiting. Early close rejects without poisoning waiters; interruption restores the flag and explicitly fails storage work. Pool locking never covers encoding or I/O.
- `ActiveSegmentWriter` borrows once per original physical batch, target-encodes original records and synchronously consumes every chunk. The lease returns before the original DATA force. Segment indexes and metadata visibility remain after their original force boundaries.
- The journal owns one 52-byte scratch buffer. Its immutable Cursor/DurableLogMetadata publication, sequence, checkpoint and failure semantics are preserved.
- Resource Lease and immutable Options are the applicable patterns. No generic Manager, per-Group worker, Runtime state, WAL format change or new persistence policy was introduced.
- The storage adapter still allocates lease/CRC objects and immutable publication values. This change does not establish zero allocation or a measured latency gain.

## Commands and actual results

Java home: `/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem`.

```text
./gradlew :hyperraft-storage:test :hyperraft-server:test --console=plain
./gradlew :hyperraft-storage:test --console=plain
```

| Invocation | Actual outcome | Evidence |
| --- | --- | --- |
| Initial sandbox invocation | NOT_RUN: wrapper cache lock denied before compilation | storage-server-sandbox.log |
| Authorized Storage + Server invocation | BUILD SUCCESSFUL, 1m19s; Storage 89 and Server 14 PASS | storage-server.log, initial-xml, initial-summary.json |
| Additional reviewed Storage boundary tests | BUILD SUCCESSFUL, 58s; Storage 92 PASS | storage-final.log, final-xml, final-summary.json |
| Final unique test set | 106 PASS, 0 failures/errors/skips; 92 Storage + 14 Server | final-summary.json |
| Timed Benchmark | NOT_RUN in this stage | Final hosted comparison is separately owned |

The second invocation supersedes the first Storage result; these runs are not 195 distinct tests. Server production and tests were unchanged after their passing first invocation.

## Correctness coverage

- Fixed golden record/journal bytes and CRC, heap/sliced/direct targets, nonzero offsets, caller byte order, maximum payload, read-only/short target rejection.
- Four-slot saturation, waiting acquisition accounting, close during last-return/reacquire, interruption, idempotent lease return and closed-view rejection.
- Ordinary 32-record batch uses one data write adapter call when it fits 64 KiB; maximum-sized records chunk without adding force. More than 32 records retains the original physical-batch forces. These are deterministic I/O-adapter assertions, not syscall profiling.
- Partial write progress, failed write/force, zero progress and changed target limit return the lease and preserve failure poisoning. No segment publication occurs before force.
- Invalid final entries beyond both a chunk and the 32-entry batch limit produce zero writes/forces and leave the log usable.
- Journal scratch identity is reused while distinct sequence/commit records survive restart; journal zero progress/changed limit cannot force or publish an incomplete record.
- Shared Group retirement/construction failure does not close the node pool; premature node close rejects before retiring Groups.
- Existing complete Storage suite covers segment rotation, legacy migration, truncate/replace/snapshot recovery, CRC corruption, metadata force uncertainty and 4096-update checkpoint boundaries. Existing Server suite covers assembly/lifecycle.

## Remaining evidence boundary

No latency, CPU, allocation or fairness improvement has been measured here. Four shared slots can still introduce storage-worker waiting under contention; the final comparable Benchmark and its allocation/CPU diagnostics must determine the net effect. No commit/Apply/term/persistence semantic relaxation is intended or supported by these results.

## Additional root verification

Java 21 command (common harness changes were present but uncommitted):

```text
./gradlew -PincludeBenchmark=true :hyperraft-integration-test:test --tests '*TypedWriteIntegrationTest' :hyperraft-benchmark:normalStageTest --tests '*OutboundPublicationNormalStageTest' --no-daemon
```

BUILD SUCCESSFUL in 3m27s. All 39 real typed-write integration tests passed with
zero failures/skips, including actual Aeron three-node writes, Apply completion,
term changes, no-quorum outcomes, restart and Group isolation. The S3 production
verification set is 106 unit tests plus these 39 integration tests (145 total).
A separate common-harness native probe fixture also passed (1 test, 4 messages);
its work-in-progress harness status and exact digest are documented under
native-publication. Neither test run is timed Benchmark evidence.
