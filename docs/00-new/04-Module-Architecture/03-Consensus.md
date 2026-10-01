# 04.03 hyperraft-consensus

## Responsibility

Raft consensus rules and decisions.

## Scope

```text
Election
Leadership
Term / Vote
Commit Decision
Read Barrier
Joint Consensus
Membership Transition
Leader Step-down
```

## Boundary

Does not own transport, WAL implementation, StateMachine execution, Snapshot files, or Sink delivery.
