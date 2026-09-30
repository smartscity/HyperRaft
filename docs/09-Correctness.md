# HyperRaft Correctness

Raft invariants: term never decreases; one vote per voter per term; committed LogEntry is never replaced; commitIndex never decreases; appliedIndex <= commitIndex; apply is contiguous; membership changes through committed configuration; Joint Consensus satisfies quorum.

Snapshot: exact applied position; stale Snapshot cannot replace newer state; only verified durable Snapshot is recovery evidence.

Durability: durable before dependent visible effect; stale completion cannot finish newer transaction; pinned ownership is retained until transfer completes.

Recovery: Recovery Metadata + Verified Snapshot + Committed Log Suffix → Recovered State.
