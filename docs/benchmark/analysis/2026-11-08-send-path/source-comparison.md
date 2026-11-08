# ACK delivery and owner handoff: source evidence

Production protocol/storage sources are unchanged from measured c3dd7f1 to
supplemental af8b7ed. The latter adds benchmark-only ACK observations. The pinned
JRaft 1.4.1 source archive is the same one identified in the
[previous source provenance](../2026-11-07-replication-breakdown/jraft-source-review.json).
Source explains dependency order, not the exclusive size of a timing difference.

## HyperRaft

[ReplicaRuntime.onPeerMessage](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaRuntime.java)
forwards the immutable message to the agent/inbox. The synchronized
[ReplicaInbox.receive](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java)
checks admission and offers the ACK to its bounded peer queue. Arrival does not
update replication progress. A later owner step extracts the message and invokes
[ReplicaProtocol.receive](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaProtocol.java).
The replication handler decodes/checks the ACK and advances the peer window.

`drainAcknowledgement` consumes at most one eligible head response per invocation.
`drainBatch` alternates peer/append work and keeps governance/transfer precedence.
`drainAhead` does not bypass queued peer messages. These are source-confirmed
ordering rules; a delayed ACK is not proof that every delay was caused by quotas.

The supplement measures: transport delivery entry; inbox admission entry (after
monitor acquisition); admission exit (before releasing the monitor); owner handler
entry; and the existing same-RPC peer ACK observation. Queue residence therefore
cannot be mislabeled as wire latency. Delivery-to-admission includes the bridge
and monitor wait; it is not exclusively lock contention.

## JRaft

The pinned `Replicator.java` source has response closures at lines 1692–1699 that
call `onRpcReturned`. That method takes the per-replicator ThreadId lock
(lines 1263–1271), preserves response sequence/inflight ownership and invokes
`onAppendEntriesReturned` (lines 1347–1353). Replication can continue through the
same callback path after valid progress. This is a different handoff from putting
an ACK into HyperRaft's replica peer inbox for a later owner step.

This does **not** mean JRaft has no RPC queue, executor scheduling, lock waiting,
or out-of-order response handling. Those individual ACK receive/queue intervals
were not measured by an equivalent probe in this run; report them as UNKNOWN,
not zero or an invented share of the total advantage.

[Versioned Replicator source](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java).
[Other twelve-position source comparisons](../2026-11-07-replication-breakdown/source-comparison.md).
