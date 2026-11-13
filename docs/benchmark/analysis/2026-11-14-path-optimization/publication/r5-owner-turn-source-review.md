# R5 owner-turn batching: source review

Reviewed production revision: `711a1a799b8a726dd10f7061b4d51ab0ad0708dd` (R5). The measured recovery source is `cc881fb07940fc1566e9311b902b2c4e404bca7a`. The links below resolve from this publication directory to the reviewed repository files; line references describe this source snapshot.

| Evidence question | Status |
| --- | --- |
| Control flow and batching prerequisites described below | **SOURCE_CONFIRMED** |
| How often each branch occurred in the measured run | **UNKNOWN** |
| Exclusive cause or quantified share of an observed performance difference | **UNKNOWN** |
| New implementation, tests or timed measurements from this review | **NO_NEW_TEST_OR_BENCHMARK_RUN** |

This is a source review, not another measurement. It does not change or replace the report's measured values or independent verification results.

## Finding

R5 postpones ordinary replication request capture until the owner turn ends. That can combine multiple small batches **if the owner actually admits them during that turn**. It does not ensure that multiple batches are admitted.

There is a confirmed early-exit case: the first batch is admitted in the outer `stepOwner` method, consuming round 0's append opportunity. The inner `progressWhileStoring` loop starts with a fresh `roundWork` value. If it collects no completion and no ACK, it records no work and exits before granting round 1, even when more requests were already queued.

This demonstrates a limit in the intended opportunity to combine work. It does **not** establish that this limit caused the measured regression or that fixing it will improve latency.

## A reproducible 64-request source scenario

This is an executable-test specification derived from source; no new test was executed for this review.

Set up an established Leader with the initialization no-op already durable and applied. Start with idle storage, no scheduled storage consumer, empty peer replication windows, no due heartbeat, and no pending peer/control/read operation that admits storage work. Apply is healthy and all requests have the current term. Pre-enqueue **64 small requests before calling the owner step**. Use the default 4,096-entry retained capacity, 32-entry batch limit, 48 KiB batch limit, and zero batch wait; each 32-request group must fit the byte limit. See [AppendSettings defaults](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/config/AppendSettings.java#L25).

| Order | What the code does | Evidence |
| --- | --- | --- |
| 1 | Begin storage and protocol turn collection; initialize round 0. | [ReplicaAgent:97](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L97) |
| 2 | The outer inbox drain consumes round 0's one append opportunity and takes the first 32 requests. The other 32 remain queued. | [ReplicaAgent:152](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L152), [AppendMailbox:68](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/AppendMailbox.java#L68) |
| 3 | `prepareAppend` retains the accepted entries but returns no send offers while turn collection is active. | [LeaderReplicationFlow:153](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L153) |
| 4 | The APPEND is retained in storage. An idle consumer is not started during `ownerBatch`, so this batch cannot produce a completion before turn finish under these preconditions. | [OrderedStorageQueue:166](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L166) |
| 5 | The inner loop finds no completion and no ACK. Its second round-0 call to `appendOpportunity()` returns false: `appends` is already 1 while `round` is still 0. | [ReplicaAgent:183](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L183), [ReplicaTurnBudget:58](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTurnBudget.java#L58) |
| 6 | Scheduling does not send during collection. `roundWork` remains false, so the loop breaks before calling `nextRound`. | [LeaderReplicationFlow:210](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L210), [ReplicaAgent:204](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L204) |
| 7 | Turn finish sends the first batch and starts the idle storage consumer. The second batch must await another owner turn. | [ReplicaAgent:102](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L102), [LeaderReplicationFlow:69](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L69), [OrderedStorageQueue:119](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L119) |

This case does not depend on requests arriving later. The remaining 32 requests were queued before the step. Storage still has 4,064 entry credits, with ample byte credits for the specified small requests ([capacity calculation](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L74)). The no-work break occurs before the next-round deadline test, so it also applies when time remains in the 250 microsecond budget.

**The first RPC already contains the maximum 32 entries. Continuing admission would not turn it into a 64-entry RPC.** The scenario establishes that a second batch can remain unadmitted despite available work and capacity. It cannot, by itself, explain a reduction in average RPC batch size. Request capture still enforces the configured entry and byte limits ([AcceptedLeaderLog:98](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/AcceptedLeaderLog.java#L98)).

## Idle, busy and ACK contrasts

| Starting condition | Round-0 work accounting | Can another append opportunity follow? |
| --- | --- | --- |
| Idle storage; outer method admits the first batch; no completion or ACK inside the loop | Outer admission consumed the opportunity but does not set the inner `roundWork`. | No: the inner loop takes the no-work exit in the scenario above. |
| Storage already busy with safe APPEND/COMMIT work; no receipt is ready; requests are queued | The outer ordinary inbox drain is skipped. The inner loop still owns its first append opportunity, and a successful `drainAhead` sets `roundWork=true`. | Yes, if the next-round deadline, count, capacity and message barriers permit it. No ACK is required for this case. |
| Outer first append has occurred; an eligible ACK is actually consumed inside round 0 | ACK handling sets `roundWork=true`. | Yes, conditionally: storage must remain safe and busy, time and credits must remain, and peer/control barriers must clear. An ACK alone does not guarantee another batch. |

The ACK case requires a valid same-term response for an existing request and an inbox order that lets the outer append execute first; it is a separate controlled fixture, not a claim that the empty-window 64-request scenario contains such an ACK. See [busy-path routing](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L129), [ACK work accounting](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L189), and [append work accounting](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java#L198).

The 250 microseconds is a limit on starting subsequent rounds, not a delay that waits for requests or guarantees four rounds. At most four rounds, 32 completion opportunities, 32 ACK opportunities and four append opportunities are reserved. Unused reservations are not recycled ([ReplicaTurnBudget](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTurnBudget.java#L12)). In addition, `drainAhead` refuses to bypass queued peer, membership or transfer work and checks available storage credits ([ReplicaInbox:269](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java#L269)). These restrictions can independently prevent a second batch.

## What can consume the network window before turn finish?

| Path | Source-confirmed behavior | Interpretation limit |
| --- | --- | --- |
| `prepareAppend` during collection | Retains entries and returns an empty offer list. | It does not capture and occupy the first ordinary data window mid-turn. |
| `flushProgress` / `sendAll` | Flush temporarily leaves collection mode; `sendAll` enqueues peers. It does not call `pump`. | Commit flush does not itself send a data batch. See [flush](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderProgressBatch.java#L35) and [sendAll](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L136). |
| Direct heartbeat | Sends an empty message without calling `session.track` on this path. | It does not occupy the tracked data window. This says nothing about its transport cost. See [heartbeat](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L122). |
| Completion of an earlier cold log read | Its owner continuation calls `replicate(peer, batch.get())` directly, which tracks and sends the captured batch. | This is a separate possible mid-turn send path; whether it occurred in the measured workload is **UNKNOWN**. See [cold-read continuation](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java#L287). |
| A data RPC from a previous turn | Its immutable request remains in the bounded window until acknowledgment or other defined retirement. New admissions cannot be appended to it. | Turn-end coalescing does not release an occupied W1 window. See [PeerReplicationWindow](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PeerReplicationWindow.java#L23). |

A commit flush can also submit COMMIT work and start an idle **storage** consumer immediately. That preserves queue order but can change the opportunity to combine adjacent storage writes. It must not be described as early consumption of the **network** window ([OrderedStorageQueue:166](../../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java#L166)). No frequency or timing share for that interaction is established here.

## Existing test boundary

[LeaderReplicationTurnTest.firstSendUsesAllEntriesAlreadyAdmittedInTheSameTurn](../../../../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/LeaderReplicationTurnTest.java#L62) manually calls `fixture.admit` twice, then finishes the turn. It verifies that two entries **already admitted by the fixture** are sent together, that the final send reports productive work, and that sending does not advance local durability or commitment.

That test does not drive `ReplicaAgent.stepOwner` / `progressWhileStoring` to establish that normal scheduling reaches both admissions. Passing it therefore does not cover the work-accounting early exit above. This review neither reran the test nor changes the recorded results of earlier test runs.

## Smallest next design and verification scope

The owner-turn orchestration should account for first-round work performed by the outer ordinary inbox drain before deciding whether the inner first round was idle. Account for that work once, while retaining the existing per-category opportunity counts. Keep that decision with the protocol owner and its turn budget; `LeaderReplicationFlow` should continue to own request capture and bounded peer windows. This is a design candidate, not an implemented change.

Do not remove the no-work exit, manufacture progress merely because a window is blocked, add a waiting timer, bypass peer/control messages, expand batch limits, or change term, durability, commit or Apply eligibility. The change must still return quickly for a genuinely empty turn and avoid a busy loop on an occupied window.

Proposed tests, all **NOT RUN** by this review:

1. Drive a real Agent from the established idle state with 64 requests already queued. Hold the storage executor and capture accepted ranges and actual transport requests. Characterize the present one-batch admission, then verify the intended second opportunity after the accounting fix when the budget permits it. Assert every RPC remains at most 32 entries and within its byte limit.
2. Start with safe storage already busy, then exercise queued appends without an ACK. Verify the current inner-loop opportunity and the unchanged admission bounds.
3. Supply a valid eligible ACK after the outer first append in a controlled inbox order. Verify continuation only while deadline, credits and message barriers permit it. Preserve ACK-before-local-durability commit restrictions.
4. Cover an exhausted round deadline, the four-round limit, insufficient entry/byte credits, a non-eligible head message, membership/transfer work and an exclusive storage operation. The accounting fix must not bypass any barrier.
5. Cover empty ingress, W1 still occupied, higher-term transition, storage failure and cancellation. Preserve idle parking, immutable request identity, explicit failure ownership and no stale send.
6. Retain the existing direct-flow coalescing tests; add Agent-level coverage rather than treating two manually supplied admissions as proof of scheduling behavior. Use controlled collaborators for deterministic boundaries; do not turn wall-clock speed into a correctness assertion.

If a later authorized diagnostic run is needed, correlate a bounded turn identifier with initial storage state, each round's completed work and exit reason, accepted index ranges, request-capture source, sent range and pre-send window occupancy. Those observations can distinguish: no additional admission; an already-full batch; a previous request still occupying W1; a cold-read continuation; or a time/control/capacity barrier. Only that correlation can test whether this source mechanism materially explains the measured result. No new probe or measurement was added here.

中文短结论：**“等这一轮结束再发”并不等于“这一轮一定多接几批”。** 源码中确实存在“外面已接一批，里面却认为本轮没干活，因此提前退出”的情况；预先排队 64 条也能说明这个控制流，不需要假设请求后来才到。但第一批已经装满 32 条时，多接一批也不会把一个 RPC 变成 64 条。它对本次差额贡献多少仍为 **UNKNOWN**，需要真实 Agent 场景和关联证据验证。**NO_NEW_TEST_OR_BENCHMARK_RUN**。
