# Recovery Flow — Local Restore + Online Catch-up

Recovery includes validation, deterministic local replay, joining an active Group, incremental or snapshot catch-up, and failure/role-specific readiness. It is a **phase**, not a permanent RecoveryAgent. Detailed IO ownership remains in `../08-thread-model/08-Recovery-Execution.md`.

```mermaid
flowchart TB
 A[Open exclusive local storage] --> V{WAL / metadata integrity and identity valid?}
 V -->|No| Q[QUARANTINED: refuse business ingress, diagnostics and authorized repair]
 V -->|Yes| S{Verified compatible local snapshot artifact and Runtime metadata available?}
 S -->|Yes| M{Safe snapshot / committed metadata consistent?}
 S -->|No| N{Complete verified history from genesis available?}
 N -->|Yes| IG[StateAgent creates distinct StateMachine and calls initialize]
 IG --> INIT[Use initialized StateMachine only with verified genesis history]
 N -->|No| REMOTE[No local replay: require safe remote snapshot / authorized source]
 REMOTE --> BLOCK[No business activation until remote recovery safety is established]
 INIT --> L
 M -->|No| Q
 M -->|Yes| IS[StateAgent creates distinct StateMachine and calls initialize]
 IS --> DEC[Storage verified artifact → Codec decodes business Snapshot]
 DEC --> R[StateAgent calls StateMachine.restore Snapshot and closes it]
 R --> L[Verify Raft metadata and safely proven local committed boundary]
 L --> P[StateAgent replay verified committed WAL suffix in order, retain uncommitted tail]
 P --> C{Restore/replay consistent and complete?}
 C -->|No| Q
 C -->|Yes| LOCAL[Local recovery complete, retain uncertain tail as uncommitted]
 LOCAL --> J[Activate Replica, resolve peers, establish Group protocol]
 J --> K{Current Leader/recovery source available?}
 K -->|No| W[Wait / diagnose, eligible voters may separately elect, no fabricated readiness]
 W --> J
 K -->|Yes| D{Required missing log range retained by source?}
 D -->|Yes| INC[Incremental Request<Replication>, conflict backtrack]
 D -->|No| REM[Receive/install verified remote snapshot artifact under fenced ownership]
 REM --> Z{Snapshot integrity, version, membership safe?}
 Z -->|No| B[Retry another authorized source or quarantine per failure class]
 B --> J
 Z -->|Yes| RDEC[Codec decodes business Snapshot, StateAgent restores and closes it under fence]
 RDEC --> INC
 INC --> H[Persist according to durability contract, advance commit safely]
 H --> AP[Apply only committed log in order, restore Runtime output replay guarantees]
 AP --> READY{Role-specific readiness conditions satisfied?}
 READY -->|No| J
 READY -->|Yes| END[Enable permitted traffic and report progress]
```

## Critical invariants

1. WAL presence or a local commit field alone does not prove a safe committed suffix. Recovery uses the existing verified durability/commit-proof protocol; uncertain entries must not be applied and may be reconciled with the new Leader.
2. Runtime SnapshotMetadata/manifest binds the business Snapshot to index, term, appliedIndex, **membership at the snapshot position**, schema/version and integrity checks. Missing required local data is recoverable only if a safe external source is available; never silently choose an inconsistent artifact.
3. New leader may not exist yet; eligible voters use the independent Election flow. Learners do not campaign. Nodes can report locally recovered status without being fully caught up, but read/write readiness follows explicit protocol guarantees.
4. Snapshot installation and log catch-up may repeat. Record failure class and retry budget; corruption or impossible continuity enters quarantine rather than unlimited retry.
5. Local restore cannot invoke external Sink side effects. Resumed delivery reconstructs versioned envelopes and durable cursors; source log truncation must honor replay/retention guarantees.

**No-snapshot branch** is legal only with a verifiable genesis/entire local history or a safe remote recovery source; missing required compacted history must use remote snapshot or quarantine. Replica activation does not mean Group/Node externally ready.

Creation, initialize, Codec decode, restore or replay failure closes created business Snapshots and the StateMachine on its StateAgent owner and leaves the Group unavailable. Pending capture Snapshots close before StateMachine.close(). No initialized empty instance can become service-ready merely because `initialize()` returned.

**Remote-bootstrap special case:** the `REMOTE` branch above is **not** permitted to fall through to ordinary `L` or activate as a restored follower. A new/empty authorized replica may join a Group under a separately defined bootstrap identity and receive a verified remote snapshot before state-serving activation; a replica with missing or corrupt mandatory local metadata remains quarantined until an explicit authorized recovery protocol establishes safety. `localCommitIndex` must be a *verified safe committed boundary*, not merely a WAL header field. Persist term/vote and validate snapshot configuration, log continuity, snapshot index/term and event reconstruction guarantees before serving. The current flow depicts the already locally recoverable branch; remote-bootstrap is a separate entry point, not an implicit shortcut.
