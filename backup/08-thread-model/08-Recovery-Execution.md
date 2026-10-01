# Recovery Execution

Recovery is a startup execution phase, not a permanent `RecoveryAgent` thread.

```mermaid
flowchart LR
    O["Open / Verify Storage"] --> M("Load durable recovery metadata")
    M --> S{"Verified snapshot artifact and Runtime metadata available?"}
    S -->|"Yes"| R("Codec decodes business Snapshot, StateAgent restores it")
    S -->|"No"| L("Use initialized genesis StateMachine only with verified history")
    R --> P("Replay proven committed local suffix")
    L --> P
    P --> E("Establish Replica protocol state")
    E --> J("Join peer replication")
    J --> C{"Log catch-up or Snapshot install?"}
    C -->|"Log"| CL("Persist / commit / apply missing suffix")
    C -->|"Snapshot"| SI("Install verified remote artifact, decode business Snapshot, resume Log")
    CL --> READY["Role/policy READY"]
    SI --> READY
```

| Phase | Execution Owner |
|---|---|
| storage open/verify | Lifecycle + exclusive Storage ownership |
| Snapshot decode/decompress | Storage verifies artifact/metadata; Codec produces business Snapshot |
| StateMachine construction, initialize and restore | StateAgent before ingress; Supplier returns a distinct instance per local Group; Codec supplies verified business Snapshot for restore |
| committed Log replay | StateAgent |
| Replica state establishment | ReplicaAgent before ingress |
| remote catch-up | normal ReplicaAgent + StorageAgent + StateAgent pipeline |

After the verified manifest's included index `S`, only safely known committed local entries `(S, safeCommitIndex]` may be replayed. Local Log presence alone does not prove commit. The no-snapshot-artifact branch requires a complete verified history from genesis; missing compacted history requires the separately authorized remote-bootstrap path or quarantine.

Readiness is role/policy-specific; corrupt storage/snapshot or unprovable committed continuity enters quarantine, not READY. Catch-up may install a verified remote snapshot before resuming replication. Sink resumes only via durable/reconstructible events and cursor. See `../flows/07-Recovery-Flow.md`.

## Recovery Boundary

`safeCommitIndex` comes from durable recovery evidence or another explicitly proven recovery rule. It is never inferred from `lastLogIndex`.

Before normal ingress is enabled, verify:

- Runtime snapshot metadata and manifest position, term and configuration;
- committed-log continuity through `safeCommitIndex`;
- `appliedIndex == safeCommitIndex` after local replay;
- Replica term/vote/configuration recovery facts;
- role-specific readiness.

A Replica may become protocol-active for catch-up before it is application-ready, but normal client traffic waits for readiness.

StateAgent calls `initialize()` before either `restore(snapshot)` from a Codec-decoded verified business Snapshot or genesis replay. Runtime keeps the snapshot's Raft metadata separately. Initialization/restore/replay failure closes the instance and cannot fall back to serving its empty state. Every business Snapshot is closed after its last consumer and before `StateMachine.close()`.
