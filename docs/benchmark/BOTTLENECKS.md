# Bottleneck attribution

Status: **NOT_VERIFIED**. The single hosted Quick establishes end-to-end latency only; no new
performance optimization is justified by stage attribution yet. Historical host contention and force cost are
investigation leads, not proven exclusive causes on the current snapshot.

| Stage | P50 | P99 | Max | Diagnosis |
|---|---|---|---|---|
| Client E2E | 7340.032 µs | 13172.736 µs | 849582.162 µs | one verified hosted Quick; cause unproven |
| Admission/encoding | N/A | N/A | N/A | no current correlated sample |
| Aeron offer/poll/response transit | N/A | N/A | N/A | no current correlated sample |
| Dispatcher/Storage queue | N/A | N/A | N/A | existing metrics; not collected in current Quick |
| WAL write/data force/metadata/directory force | N/A | N/A | N/A | existing optional physical observations |
| Follower replication/quorum | N/A | N/A | N/A | parallel work; no current critical path |
| Apply/commit-to-apply | N/A | N/A | N/A | backlog entries are not duration |

This diagram describes dependencies, not a measured flame graph. Owning ordering:
[write batching](../engineering/Write-Batching-Implementation-2026-10-25.md).

```mermaid
sequenceDiagram
    participant C as Client
    participant L as Leader dispatcher
    participant D as Leader storage
    participant F as Followers
    participant A as State stripe
    C->>L: Admission, encode, Aeron, queue
    par Local durable append
        L->>D: Reserved immutable batch
        D-->>L: Durable completion
    and Bounded replication overlap
        L->>F: Replicate batch
        F-->>L: ACK after durable append
    end
    Note over L: Local durability and quorum rules gate commit
    L->>A: Committed entries
    A-->>L: Applied result
    L-->>C: Encoded response and completion
```

No per-request histogram arithmetic is used. Existing optional version-specific
[diagnostics](../../scripts/benchmark/diagnostics/README.md) need binding validation
before use on this source. CPU, allocation, lock/context-switch, GC and force
attribution remain N/A until actual collection. Uninterruptible user callbacks
still share stripes; no evidence justifies a new Scheduler or per-Group pools.
