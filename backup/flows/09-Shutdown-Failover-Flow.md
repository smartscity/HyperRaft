# Shutdown and Unexpected Failover — Node Orchestration

This file invokes [Election](05-Election-Flow.md) and [Leadership Transfer](06-Leadership-Transfer-Flow.md) without duplicating either protocol. A Node can host many independent Groups, including Leaders, Followers and Learners.

## Planned graceful drain

```mermaid
flowchart TB
    R[Authorize and register drainNode operation] --> P[Preflight every hosted Group and in-flight accepted operations]
    P --> V{Safe successor and quorum-after-exit for all affected Groups?}
    V -->|No| F[Reject or report not safely drainable]
    V -->|Yes| D[Mark DRAINING, block new placement and reroute ingress safely]
    D --> G{Any local Leader Groups remain?}
    G -->|Yes| T[Invoke per-Group Leadership Transfer with deadline]
    T --> K{Actual leadership no longer local and Group safe?}
    K -->|No| A[Remain DRAINING or explicitly abort, reconcile each affected Group]
    K -->|Yes| G
    G -->|No| B[Recheck live quorum-after-exit, membership, ownership and accepted ops]
    B --> C{All final gates satisfied?}
    C -->|No| A
    C -->|Yes| I[Quiesce remaining ingress and resolve or expose ambiguous accepted requests]
    I --> S[Flush required durability and durable event/cursor checkpoints]
    S --> X[Stop Agents and transport in dependency order, report STOPPED]
```

**Abort:** only reopen ingress if routing and role/epoch checks still authorize the Node. A partially transferred Node cannot automatically return to its former preflight state. A replayable Sink backlog need not block drain when event retention and cursor guarantees are verifiably preserved.

## Unexpected crash or partition

```mermaid
flowchart LR
    A[Replica Leader unreachable under Raft timing] --> B[Eligible voters trigger per-Group election]
    B --> C{Effective quorum elects new Leader?}
    C -->|Yes| E[New Leader reconciles logs, clients refresh routes and deduplicate retries]
    C -->|No| F[Writes unavailable until valid quorum restored]
```

A partition cannot authorize two valid concurrently writable Leaders: stale owners must fence writes and read barriers. Crash recovery uses [Recovery](07-Recovery-Flow.md), not planned drain.
