# Snapshot, Diagnostics and Observability View(todo)
Snapshot management requests/observes Snapshot operations; execution remains Runtime/ManagedState/Storage responsibility.

Diagnostics are read-only by default and inspect Replica, Log, Snapshot, Storage, queue/backpressure, recovery, and NodeDiscovery state.

Observability semantics are owned by `../12-Observability/00-README.md`.
