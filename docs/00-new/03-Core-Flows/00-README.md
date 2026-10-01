# 03. HyperRaft Core Flows

## Purpose

Use end-to-end flows to validate the approved Architecture, Domain Model, Module Architecture, and Code-Level Design.

Each document prioritizes Mermaid diagrams. Text is limited to:

- Goal
- Main Flow
- Key Invariants
- Open Questions / Validation Points

## Flow Order

```text
01-Server-Startup-Flow.md
02-Local-Recovery-Flow.md
03-Discovery-And-Group-Join-Flow.md
04-Election-Flow.md
05-Heartbeat-And-Leadership-Flow.md
06-Log-Replication-And-Durability-Flow.md
07-Write-Flow.md
08-Read-Flow.md
09-Membership-Change-Flow.md
10-Snapshot-Capture-Flow.md
11-Snapshot-Install-And-Catchup-Flow.md
12-Sink-Delivery-And-Replay-Flow.md
13-Leader-Failover-Flow.md
14-Server-Shutdown-Flow.md
15-Control-Plane-Operation-Flow.md
```

## First Validation Pass

Start with:

```text
01 Startup
02 Recovery
04 Election
05 Heartbeat
06 Replication / Durability
07 Write
08 Read
14 Shutdown
```
