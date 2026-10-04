# Segment / Recovery

`FileLogStorage` discovers deterministic `LogSegment` files, validates the
versioned checksummed records, and rebuilds primitive offset/term indexes
before Runtime starts a Replica. It then removes only proven unpublished tail
bytes or logically obsolete whole segments. `ReplicaRecovery` remains the
owner of Snapshot restore and committed StateMachine replay; Storage does not
perform business replay.

The current [Segmented Log Format](07-Segmented-Log-Format.md) owns the exact
file schema, scan order, torn-tail rule, and crash consistency boundaries.
Segment types are internal implementation details and do not become public
Core or Runtime APIs.
