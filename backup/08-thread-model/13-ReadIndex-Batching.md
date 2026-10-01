# ReadIndex Batching — Required in v1

**Purpose / owner:** merge compatible linearizable reads for one Group into a quorum-confirmed read barrier. A Group's `ReadBatcher` is **logical state owned by its ReplicaAgent**, not a separately scheduled consumer; StateAgent performs Apply-gated application reads. This follows JRaft's batching principle without importing its threading model. See `../flows/03-Read-Flow.md`, `../09-Raft-Protocol.md` and `12-Queue-Handoff.md`.

## Correctness and execution

1. Admit only a valid Leader request after checking deadline, current leadership epoch, membership generation, the **current-term committed-entry prerequisite**, available read queue and reserved eventual StateAgent completion/Apply credits. Group eligible requests by `(GroupId, term, membershipGeneration, leadershipEpoch, LINEARIZABLE, barrierGeneration)`. Expired requests never enter a batch.
2. Seal a batch at `64`, on the end of the current owner duty-cycle drain, or on a bounded `50 µs` sustained-arrival ceiling (whichever is first). **Only include requests received before the fresh confirmation round begins.** Capture the current `commitIndex` as this batch's `readIndex` before sending a round-specific context to current voters through ReplicaAgent's normal Raft transport. A cached heartbeat ACK never confirms a fresh batch.
3. ReplicaAgent correlates responses to the same context/term/membership/leadership epoch. Stable membership requires the current voter quorum; Joint Consensus requires **both** old and new voter quorums. On higher term, role/epoch/configuration change, barrier failure or deadline, invalidate affected unfinished reads and release credits. A timeout after potentially executing a read is reported through the API's explicit timeout/ambiguous-result contract, not fabricated success.
4. After a valid barrier, submit `PendingRead { requestId, groupId, term, leadershipEpoch, membershipGeneration, readIndex, deadline, query, completionHandle }` to the right StateAgent using already-reserved credits. StateAgent waits asynchronously on applied-index progress and serializes the query against Apply; it does not spin. Enforce deadline and barrier validity before execution. If the read policy requires continued Leader authority, revalidate at execution; using conservative fail-on-epoch-change is the v1 policy.
5. Success and every failure path release batch/pending-Apply/completion credits **exactly once**. Do not admit new barriers when the bounded waiting-Apply registry is saturated. Do not allocate the entire per-ReplicaAgent pending-read budget for every Group; assigned Groups share it. STALE follower reads follow a separate route; lease reads and follower linearizable reads are not part of v1.

## Initial settings — benchmark-required baselines

| Key | v1 initial value | Scope / meaning |
|---|---:|---|
| `hyperraft.read.batchSize` | 64 | maximum requests per Group barrier |
| `hyperraft.read.maxDelayMicros` | 50 | ceiling only under continued arrivals; flush earlier at duty-cycle drain |
| `hyperraft.read.ringBuffer.producer` | `SINGLE` | existing ReplicaAgent owner-local batch ring; external ingress follows the bounded client channel |
| `hyperraft.read.ringBuffer.waitStrategy` | `OWNER_POLL` | existing ReplicaAgent duty cycle; not an LMAX wait strategy |

The owner-local array is not an additional producer-consumer queue with an independent reader. If a measured bottleneck requires a Disruptor ingress bridge, document its actual producer cardinality, dedicated consumer ownership, bounded completion credits and latency comparison before adopting it. No new ReadIndex thread pool is created by default.

`hyperraft.read.queueCapacity`, `hyperraft.read.maxPendingApply` and the admission/overload policy are defined by the read rows in `12-Queue-Handoff.md`; those budgets are shared across Groups assigned to one ReplicaAgent.

## Verification and performance gates

- Compare disabled/1/16/64/256-concurrency batches to equivalent-topology JRaft on identical hardware. Report p50/p99, confirmations per 1000 reads, mean/max fill, CPU, GC and queue occupancy; do not assert superiority without evidence.
- Reject stale heartbeat ACKs, later-arriving requests, wrong context/term/Group and invalid Joint quorums. Verify the current-term committed-entry prerequisite.
- Interleave Apply, reads, membership changes, Leader step-down, deadline cancellation and restart. No query before its applied barrier; no double-completion, credit leak, busy spin or blocking ReplicaAgent.
- Saturate both pending batches and waiting-Apply credits while writes are advancing; new reads receive explicit BUSY and protocol/Apply progress continues.
