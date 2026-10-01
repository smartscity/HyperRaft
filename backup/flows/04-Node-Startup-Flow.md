# Node Startup Flow

Node startup is distinct from Client SDK `open/connect` and invokes the independent Recovery flow; it does not embed election algorithms.

```mermaid
flowchart TB
 N[HyperRaftNode.open] --> V[Validate identity/config and acquire local ownership]
 V --> T[Initialize NodeRuntime, transport and bounded Agent queues]
 T --> SF[Per Group: resolve registration, StateAgent creates StateMachine and initializes]
 SF --> R[[Invoke 07-Recovery-Flow: local restore / verified protocol state]]
 R --> F{Local state safe?}
 F -->|No| Q[Quarantine / report diagnostics / no ingress]
 F -->|Yes| A[Activate each Replica at recovered term/role constraints]
 A --> D[Discover endpoints, establish peer communication]
 D --> S{Valid leader visible?}
 S -->|Yes| J[Join replication / catch-up, evaluate service readiness]
 S -->|No, election timer expires and eligible voter| E[[Invoke 05-Election-Flow]]
 E --> J
 J --> G[Expose role-specific readiness, SDK routes accordingly]
```

`READY` is not a single global promise that all replicas match the Leader tail. Quorum/leadership, write admission, safe reads, and diagnostics have distinct gates. No recovered node may infer that an uncertain local WAL tail was committed.

**Admission clarification:** `HyperRaftNode.open` does not mean every Group is writable. A per-Group failure may be quarantined and reported independently; if Node-level identity or shared storage ownership is unsafe, fail the Node before activating any Group. The recovered voter does not become Leader merely because peers are absent; only the [Election](05-Election-Flow.md) determines Leader authority. If no Leader is yet available, publish local-recovery/diagnostic status and keep retrying rather than claiming catch-up completion.

Business supplies `Supplier<? extends StateMachine>` through GroupRegistration. StateAgent obtains a distinct instance per local Group and calls `initialize()` once, then restores/replays before service; election and Apply never recreate it. Snapshot/recovery failure closes the instance and cannot fall back to serving empty state. See [assembly contract](../14-Code-Level-Design/03-Public-API.md).
