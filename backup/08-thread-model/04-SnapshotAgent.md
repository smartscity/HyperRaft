# SnapshotAgent


## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.snapshotAgents` | `1` | Snapshot background threads per Node |
| `hyperraft.runtime.snapshotAgent.maxConcurrent` | `1` | Concurrent Snapshot jobs per SnapshotAgent |

Snapshot work is background and must not steal ownership of mutable Application State.

`SnapshotAgent` owns expensive background work after StateAgent captures a stable business Snapshot and Runtime binds separate SnapshotMetadata. It passes only that business Snapshot to the registered Codec; it never asks StateMachine for Raft metadata or reads live state.

| Work | Ownership |
|---|---|
| Snapshot serialization | Background owner |
| checksum / verification preparation | Background owner |
| Snapshot compression | Background owner |
| local persistence dispatch | Producer to StorageAgent |
| remote archive dispatch | Producer to ArchiveAgent |

```mermaid
flowchart LR
    S["Business Snapshot + Runtime metadata"] --> E("Codec encodes business Snapshot")
    E --> C("Compress if configured")
    C --> V("Build checksum / verification metadata")
    V --> L["StorageAgent"]
    L --> D("Persist + force/fsync")
    D --> P{"Durable Snapshot verified?"}
    P -->|"Yes"| A[["Archive Queue"]]
    P -->|"No"| F("Fail candidate / keep previous recovery anchor")
    A --> AA["ArchiveAgent"]
```

SnapshotAgent never rereads mutable online State. Initial compression is LZ4; GZIP is reserved for future cold artifacts.

## Unified resource policy

Background work uses fixed capacity and defers rather than blocking StateAgent. See `12-Queue-Handoff.md` and centralized creation via `Thread-Resource-Factory.md`. Values are benchmark-to-validate starting points, not independently tunable promises.

## Persistence / Archive Ordering

Required recovery ordering:

```text
stable capture
→ encode/compress/checksum
→ local persist + force/fsync
→ verify durable artifact
→ publish/update recovery anchor
→ optional remote archive
```

Remote archive cannot make an unverified local candidate authoritative. An early remote upload, if ever added, is only a temporary non-authoritative object until verification and recovery-anchor rules are satisfied.
