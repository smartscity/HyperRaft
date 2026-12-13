# Replica dispatcher idle policy

## Pre-change review

Base `0fb9972`. The [previous profile](Write-Tuning-2026-12-13.md#sampling-scope)
identified the shared Replica dispatcher among CPU consumers. The original
200 µs idle poll repeats the read and heartbeat checks even when every
hosted Group is waiting for a follower append. Only a storage completion
can then resume the [ordinary protocol turn](../05-Code-Level-Design/08-Runtime/02-Replica.md).
The profile includes startup and does not quantify the savings from this
policy.

A structural screen covered 684 tracked production Java files. No screened
infrastructure imports appeared in Core or Consensus. The existing Replica
facade and inbox are large, so the idle policy owns the scheduling choice.

| Priority and audit categories | Review and action |
| --- | --- |
| P0 B G K M | Preserve the one serial owner, durable acknowledgement, read invalidation and stop ordering. The existing completion signal alone wakes the submitting owner for storage. |
| P1 A D E N O | Keep roster publication in ReplicaDispatcher. Put the bounded polling decision and waiter in a private policy. No changes to scheduling priority or queues. |
| P1 C F H L | Select at construction. ReplicaStorage owns the kind and status of the operation. Keep the fatal barrier semantics and existing error propagation. |
| P2 I J P | No metrics or diagnostic fields enter the decision. No new timer, executor, public API, wire or storage format. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
| --- | --- | --- |
| Shared polling | Policy Object | Use a package-local idle policy. It checks all members of the existing copy-on-write roster. A hosted Group cannot lengthen another runnable Group's pause. |
| Notification | Observer | Reuse StorageCompletionSignal and wake on roster change. Signals confer no protocol authority. |
| Durable handoff | Command and State | Reuse the typed storage operation with an explicit follower kind. The worker never performs the continuation. |
| Assembly | Factory | Sample the optional setting at construction. No new Facade, Builder, handler chain, Strategy hierarchy or multi-owner lifecycle. |

## Decision

`hyperraft.experimental.replicaIdle` defaults to false. On an empty pass,
use the existing 200 µs polling cadence unless every member of a nonempty
roster is waiting for unfinished follower replication storage submitted
on this very worker. That operation follows the transition to Follower and
invalidates former Leader reads. It blocks election, inbox, snapshot and
administrative execution until completion. A Leader, an available Follower,
a vote, a snapshot operation, an uncollected completion or an unrelated
storage task keeps the ordinary cadence.

The optional pause requests at most 1 ms. Completion can unpark immediately,
including a completion before park. Register a waiter before validating
the roster identity so a dynamic host or unhost either invalidates the pass
or signals the waiter. Close cancels the existing task. The bounded poll
remains a fallback. Scheduling delay in the host is outside this bound.
Iterate each immutable roster by index without allocating a per-pass iterator.

## Validation plan

Check the default, mixed Groups, role transitions, owner identity, completion
before park, roster changes, failure and shutdown. Keep comparison of CPU per
operation separate from latency and throughput. A bundled comparison cannot
isolate the contribution from this setting.

## Architecture and design pattern review

* `ReplicaIdlePolicy` owns one volatile waiter, a roster supplier and the
  pause strategy. The supplier reads the existing immutable roster. The
  policy rechecks it after arming and releases the waiter in a
  `finally` block. It never holds a roster lock during a replica turn.
* The new storage kind has the full barrier's original failure and
  replication permissions. The submitting thread is checked against
  `StorageCompletionSignal`. A completed operation cannot request the
  longer pause. The facade only delegates a package-private idle query.
  No existing class gained mutable scheduling fields or an extra protocol
  state machine.
* `ReplicaDispatcherIdleTest` uses an injected park action to check the
  requested intervals and real completion and roster signals. It also
  exercises mixed rosters, Leader work and stop while a Follower write is
  pending. `FollowerAppendBatchTest` covers the shared operation's failed
  publication and restart boundaries. The [combined validation record](Write-Lookahead-2026-12-13.md)
  owns execution results.
