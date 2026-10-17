# HyperRaft core flows

Flows describe runtime ordering and failure handling. Owning types, formats,
and API schemas remain in Module Architecture and Code-Level Design.

| Flow | Current phase |
| --- | --- |
| [01 Server startup](01-Server-Startup-Flow.md), [02 Local recovery](02-Local-Recovery-Flow.md), [03 Discovery and Group join](03-Discovery-And-Group-Join-Flow.md) | Implemented baseline; compare each diagram with current ServerConfig and hosting code. |
| [04 Election](04-Election-Flow.md), [05 Heartbeat and leadership](05-Heartbeat-And-Leadership-Flow.md), [06 Replication and durability](06-Log-Replication-And-Durability-Flow.md) | Implemented Raft path. |
| [07 Write](07-Write-Flow.md), [08 Read](08-Read-Flow.md), [09 Failover](09-Leader-Failover-Flow.md), [10 Shutdown](10-Server-Shutdown-Flow.md) | Implemented Client/Server path. |
| [11 Membership change](11-Membership-Change-Flow.md), [12 Snapshot capture](12-Snapshot-Capture-Flow.md), [13 Snapshot install](13-Snapshot-Install-And-Catchup-Flow.md) | Implemented governance and recovery paths. |
| [15 Control Plane operations](15-Control-Plane-Operation-Flow.md), [16 Group placement](16-Group-Placement-Flow.md), [18 Rebalance convergence](18-Rebalance-Convergence-Flow.md) | Implemented Control Plane paths; the Control process is separate from Server. |
| [14 Sink delivery and replay](14-Sink-Delivery-And-Replay-Flow.md) | Future design only; no Sink runtime exists in this baseline. |
| [17 Client startup and routing](17-Client-Startup-And-Routing-Flow.md) | Retained future generic transport/Group-move proposal. Current builder/bootstrap behavior is in the [Client contract](../05-Code-Level-Design/09-Client/01-Client.md). |

Flow identifiers remain stable. Retained diagrams may use proposed classes;
their current implementation sections and owning APIs identify what exists.
A future flow is not implementation approval or an Architecture Freeze.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 03. HyperRaft Core Flows

## Flow Order

The order follows:

```text
Server lifecycle
    ↓
Raft core path
    ↓
Failure / shutdown
    ↓
Low-frequency governance / extension flows
```

```text
01-Server-Startup-Flow.md
02-Local-Recovery-Flow.md
03-Discovery-And-Group-Join-Flow.md
04-Election-Flow.md
05-Heartbeat-And-Leadership-Flow.md
06-Log-Replication-And-Durability-Flow.md
07-Write-Flow.md
08-Read-Flow.md
09-Leader-Failover-Flow.md
10-Server-Shutdown-Flow.md
11-Membership-Change-Flow.md
12-Snapshot-Capture-Flow.md
13-Snapshot-Install-And-Catchup-Flow.md
14-Sink-Delivery-And-Replay-Flow.md
15-Control-Plane-Operation-Flow.md
16-Group-Placement-Flow.md
17-Client-Startup-And-Routing-Flow.md
```

## Priority

### P0 — Core runtime path

```text
01 Startup
02 Recovery
03 Discovery / Group Join
04 Election
05 Heartbeat / Leadership
06 Replication / Durability
07 Write
08 Read
09 Leader Failover
10 Shutdown
17 Client startup / routing (active connections and Group movement)
```

### P1 — Raft governance / recovery

```text
11 Membership Change
12 Snapshot Capture
13 Snapshot Install / Catch-up
```

### P2 — External delivery / operations

```text
14 Sink Delivery / Replay
15 Control Plane
16 Group Placement (desired assignment and reconciliation; no Leader selection)
```

</details>
