# Recovery Sequence UML

**Purpose:** show local verification/replay followed by protocol-driven catch-up or election. This is a component interaction view of `../flows/07-Recovery-Flow.md`, not a second definition of recovery or membership safety rules.

```mermaid
sequenceDiagram
    autonumber
    participant N as HyperRaftNode / NodeRuntime
    participant ST as StorageAgent
    participant C as Codec
    participant BS as Business Snapshot
    participant SM as StateMachine
    participant SA as StateAgent
    participant RA as ReplicaAgent
    participant P as Current Leader or Peers

    N->>ST: exclusive open and verify WAL, metadata and snapshot manifest
    alt Corruption or invalid committed recovery proof
        ST-->>N: recovery failure details
        N->>N: quarantine affected Group, no business ingress
    else Local storage verification succeeds
        ST-->>N: valid recovery metadata and optional verified snapshot artifact
        N->>SA: resolve GroupRegistration and create Group-local StateMachine
        SA->>SM: initialize()
        SM-->>SA: initialized private state, not serving
        alt Verified snapshot exists
            ST->>C: verified encoded chunks and manifest
            C-->>BS: decoded business state
            BS-->>SA: owned Snapshot
            SA->>SM: restore(Snapshot) under StateAgent ownership
            SM-->>SA: void return
            SA->>BS: close decoded Snapshot
            SA-->>N: restored applied boundary from verified Runtime metadata
        else No snapshot with complete verified history from genesis
            N->>SA: use initialized state only with verified genesis history
            SA-->>N: genesis applied boundary
        end
        N->>ST: read locally proven committed range after restored boundary
        ST-->>SA: verified committed entries for ordered replay
        SA->>SA: apply deterministically, rebuild recoverable Runtime output state
        SA-->>N: recovered appliedIndex
        Note over N,ST: Retain valid uncommitted log suffix for Raft reconciliation
        N->>RA: activate replica with recovered term, vote and membership state
        RA->>P: resolve endpoints and start Raft protocol
        alt Leader reachable with required incremental suffix
            P-->>RA: protocol-validated Request<Replication> for missing log range
            RA->>ST: persist accepted entries per durability contract
            ST-->>RA: durability completion
        else Leader requires snapshot installation
            P-->>RA: snapshot chunks and verified recovery metadata
            RA->>ST: stage and verify snapshot, publish atomically
            ST-->>RA: durable verified installed snapshot
            ST->>C: verified installed chunks and manifest
            C-->>BS: decoded business state
            BS-->>SA: owned Snapshot
            RA->>SA: fence local apply and install coherent snapshot state
            SA->>SM: restore(Snapshot)
            SM-->>SA: void return
            SA->>BS: close decoded Snapshot
            SA-->>RA: installed appliedIndex from verified Runtime metadata
            Note over RA,P: Resume protocol-validated incremental replication
        else Leader unavailable
            Note over RA,P: Discover peers, eligible voters may enter separate Election Flow
        end
        opt Newly committed entries become available
            RA->>SA: enqueue newly committed range only
            SA-->>RA: progress notification after ordered apply
        end
        RA-->>N: role-specific local/Group readiness facts
        N->>N: enable only permitted ingress, resume cursor-based Sink replay when safe
    end
    opt Construction, initialization, restore or replay failure
        SA->>SA: mark Group unavailable and reject business ingress
        SA->>SM: close created instance after releasing captures
    end
```

Local replay is limited by a verified committed boundary; uncommitted suffixes stay subject to Raft conflict reconciliation and may not be applied. With no snapshot, this sequence requires complete verified history from genesis; missing mandatory history takes the separate authorized remote-bootstrap or quarantine path in `../flows/07-Recovery-Flow.md`. Storage verifies the artifact, Codec decodes a business Snapshot, StateAgent calls `restore(snapshot)` and closes the Snapshot even on failure. Runtime metadata supplies the position; StateMachine does not return one. Snapshot install requires a verified, fenced, atomic transition, not merely a `restore` call. Recovery does **not** require a remote Leader to exist before the Node runtime can finish local startup. READY is independently evaluated per node and Group role; a locally recovered replica is not automatically eligible for linearizable reads or writes. Corrupt remote artifacts are retried or quarantined according to explicit policy.
