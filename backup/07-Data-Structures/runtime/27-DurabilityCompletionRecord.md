# DurabilityCompletionRecord

**Purpose and usage.** StorageAgent-to-ReplicaAgent terminal result for one admitted WAL operation. **Package:** `runtime.handoff`; **module:** `hyperraft-runtime`. StorageAgent produces it after a force or a definite failure; ReplicaAgent accepts only matching operationSequence/logGeneration/returnToken. See [Storage LLD](../../14-Code-Level-Design/12-Storage-WAL.md) and [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Meaning |
|---|---|---|
| `groupId` | `GroupId` | Affected Group |
| `durableIndex` | `long?` | Highest verified local durable index on success |
| `operationSequence` | `long` | Correlates submitted work |
| `logGeneration` | `long` | Stale completions cannot advance new Log generation |
| `status` | bounded success/error code | Positive only after required force |
| `returnToken` | `CompletionToken` | Reserved exactly-once terminal slot |

A range force may cover several operations, but every admitted operation's return credit must be accounted for exactly once. No result is silently dropped, including after client timeout or shutdown. A completion proves local durability, not Raft quorum Commit.
