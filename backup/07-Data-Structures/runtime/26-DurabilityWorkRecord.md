# DurabilityWorkRecord

**Purpose and usage.** Ordered WAL truncate/append/force work from ReplicaAgent to StorageAgent. **Package:** `runtime.handoff`; **module:** `hyperraft-runtime`. ReplicaAgent reserves storage work and return credits, retains the encoded payload lease, and publishes this bounded record. StorageAgent alone calls WalStore; it releases lease and returns one completion. See [Storage LLD](../../14-Code-Level-Design/12-Storage-WAL.md) and [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Meaning |
|---|---|---|
| `groupId` | `GroupId` | One Group's WAL |
| `truncateIndex` | `long?` | When present, delete from this index inclusive before replacement append; never committed prefix |
| `entries` | `EncodedEntryBatch` owned lease | Bounded encoded range, may be empty for force-only work |
| `operationSequence` | `long` | Storage owner ordering and force coverage |
| `logGeneration` | `long` | Truncation/replacement fence |
| `returnToken` | `CompletionToken` | Reserved completion path |

No positive durable fact arises from append alone. Work remains tracked until its force result is returned and all consumers release the payload. Physical slot layout is implementation-specific, not a second field authority.
