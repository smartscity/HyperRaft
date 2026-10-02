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
```
