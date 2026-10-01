# ArchiveAgent


## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.archiveAgents` | `1` when enabled | Archive threads per Node |
| `hyperraft.runtime.archiveAgent.maxInflight` | `2` | Bounded remote archive operations |

ArchiveAgent performs remote object-storage work and never blocks ReplicaAgent/StateAgent.

`ArchiveAgent` owns slow remote archive IO such as S3-compatible object storage.

| Work | Ownership |
|---|---|
| remote Snapshot upload | Remote IO owner |
| archived Log upload | Remote IO owner |
| remote retry/backoff | Exclusive |
| archive completion/status | Exclusive |
| archive compression | Background owner |

```mermaid
flowchart LR
    SPA["SnapshotAgent"] --> Q["Archive Queue"]
    SEG["Archive-ready Log Segment"] --> Q
    Q --> AA["ArchiveAgent"]
    AA --> OBJ["S3-compatible Object Storage"]
```

ArchiveAgent is optional and exists only when remote archive is enabled.

## Unified resource policy

The archive queue budget is defined in `12-Queue-Handoff.md`; max in-flight is `2`. Retain local data and defer rather than block hot Agents. Values are benchmark-to-validate starting points, not independently tunable promises.

## Retention Rule

Remote upload completion does not by itself authorize deletion of local Log/Snapshot data.

Local reclamation requires proof that:

- a valid recovery chain remains;
- required Sink/Event replay positions remain available;
- the remote artifact is verified and addressable;
- no active Snapshot/install/recovery reader still owns the local artifact.
