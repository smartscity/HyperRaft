# Operation State(todo)
Long-running operations may use:
```text
PENDING → RUNNING → SUCCEEDED
                  ↘ FAILED
```
Examples: rollout, Node drain, membership migration, Snapshot. Persistence belongs to Control Plane storage, not Raft Log.
