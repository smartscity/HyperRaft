# JRaft 1.4.1 source comparison

The benchmark pins JRaft 1.4.1. This review uses the official Maven source
artifact and records its hash plus the local binary hash in
[source provenance](jraft-source-review.json). Versioned GitHub links below
provide navigation; line ranges refer to the downloaded source artifact.
Source structure explains dependencies, not their exclusive measured cost.

## S1 Admission

NodeImpl.apply publishes to an apply Disruptor. Its consumer batches tasks and
checks disk-queue capacity. LogManagerImpl assigns logical indices, retains
entries in memory and queues persistence; diskId tracks durability separately.
With capacity available, a later batch need not wait for previous disk
completion. Locks, queue bounds and scheduling still impose waits.

HyperRaft now permits bounded ordinary admission during classified APPEND or
COMMIT storage work. PendingLeaderAppends owns logical reservations separately
from durable lastIndex; at most two pending batches wait beyond one actual I/O
operation. LeaderAppendFlow coalesces contiguous pending entries within the
existing limits and submits them only when storage is idle. JRaft ACCEPT is at log-manager entry, before
index assignment; HyperRaft RESERVED follows reservation/binding. Thus the
admission timing endpoints are not identical.

- [NodeImpl](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/NodeImpl.java): 292–315, 1389–1473, 1736–1774.
- [LogManagerImpl](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java): 326–384, 1045–1055.
- [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java), [ReplicaStorage](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java), [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java).
- [JRaft ACCEPT probe](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/JraftStageAgent.java), [timing reducer](../../../../scripts/benchmark/normal_stage_analysis.py).

## S2 Storage

JRaft batches tasks at admission and can combine submitted batches again at the
disk consumer before RocksDB WriteBatch. Sync is enabled in this benchmark and
propagated to WriteOptions. Equal applyBatch/RPC limits do not establish equal
realized disk batches or force counts.

HyperRaft reserves ahead, then combines pending requests within its existing
batch limits and submits one actual batch to the shared storage executor. Its
FileLogStorage writes segments and publishes durable metadata. This is a
different storage path; attributing the entire gap to batching or force counts
requires per-batch measurements.

- [LogManagerImpl](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java): AppendBatcher, 465–598.
- [RocksDBLogStorage](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/RocksDBLogStorage.java): WriteOptions at 205–206; executeBatch at 329–338; appendEntries at 542 onward.
- [FileLogStorage](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java), [benchmark settings](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountReplica.java).

## S3 Replication and dispatch

Both engines can overlap local append I/O with replication. Do not depict
HyperRaft as necessarily disk-then-send.

JRaft Replicator passes successful follower progress to BallotBox.commitAt.
Successful local persistence also grants a ballot via LeaderStableClosure.
A satisfied quorum advances in-memory committed progress and calls
FSMCaller.onCommitted. This does not require every possible quorum to include
the leader's own disk vote.

HyperRaft can observe allowed ACKs during storage work, but advanceCommit
returns while storage is busy. Eligible progress submits an explicit commit
persistence task. Existing timestamps do not isolate all completion-collection
and slot-availability costs.

- [Replicator](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java): getNextSendIndex, onAppendEntriesReturned (1531–1535), sendEntries.
- [BallotBox](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/BallotBox.java): commitAt, 99–142.
- [LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java): advanceCommit.

## S4 Commit to Apply

JRaft onCommitted queues an event; FSMCaller coalesces committed progress and
executes business work in order. This ordinary commit path has no equivalent
standalone per-advance commit-index file write. That does not mean JRaft has no
durable logs, term/vote records or other metadata persistence.

HyperRaft explicitly persists commit progress before it becomes available to
Apply. Already-running Apply can observe published storage state directly;
the same owner callback is not a prerequisite for every request. Changing the
persistence contract requires recovery-design review. JRaft still incurs
business queueing and preceding work, reflected in position 12.

- [FSMCallerImpl](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/FSMCallerImpl.java): 244–268, runApplyTask at 399 onward, doCommitted at 520 onward.
- [ApplyGroup](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java), [LeaderReplicationFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java), [FileLogStorage.commit](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java).

## S5 Result observation

This is a benchmark-adapter difference, not a universal JRaft API advantage.
HyperRaftNormalLane.poll checks append completion, commit/applied visibility and
receipt identity, then encodes/decodes and completes its result. JraftAccount-
StateMachine completes the encoded result after account.apply; dependent
decoding and lane completion propagate it. Both ultimately require the driver
to observe a completed future.

The extra HyperRaft poll/progress-observation dependency is confirmed; its
share of the 1.896 ms gap is not separately measured. The general server
WriteApplication/RPC-poller path is not the normal lane used here.

- [HyperRaftNormalLane.poll](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java).
- [JraftAccountStateMachine.apply](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java).
- [JraftAccountReplica.append](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountReplica.java), [JraftAccountLane.submit](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountLane.java).

## S6 Pipeline evidence and boundaries

Position 6 is RESERVED to IO_BEGIN. It now includes pending-write residence
and dispatch preparation before SUBMITTED, plus remaining submission and shared
worker delay afterwards. Existing markers exactly partition each request; neither
part isolates a pure queue cost. Position 1+9 and E2E determine whether earlier
admission saves time or merely moves waiting.

- [PendingLeaderAppends](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PendingLeaderAppends.java)
- [Pipeline partition analysis](../../../../scripts/benchmark/normal_pipeline_analysis.py)
- [Implementation and correctness](../../../engineering/Normal-Write-Pipelined-Admission-2026-11-07.md)
