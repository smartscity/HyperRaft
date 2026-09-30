# HyperRaft Data Structures

This directory is the field-level Source of Truth. Each core structure has one numbered file for direct review and implementation.

| Order | Structure | Source of Truth |
|---:|---|---|
| 01 | `ClusterId` | `01-ClusterId.md` |
| 02 | `NodeId` | `02-NodeId.md` |
| 03 | `GroupId` | `03-GroupId.md` |
| 04 | `SinkId` | `04-SinkId.md` |
| 05 | `Endpoint` | `05-Endpoint.md` |
| 06 | `Cluster` | `06-Cluster.md` |
| 07 | `Node` | `07-Node.md` |
| 08 | `Group` | `08-Group.md` |
| 09 | `Replica` | `09-Replica.md` |
| 10 | `Log` | `10-Log.md` |
| 11 | `LogEntry` | `11-LogEntry.md` |
| 12 | `Command` | `12-Command.md` |
| 13 | `Query` | `13-Query.md` |
| 14 | `Membership` | `14-Membership.md` |
| 15 | `GroupMembershipConfig` | `15-GroupMembershipConfig.md` |
| 16 | `PeerReplicationProgress` | `16-PeerReplicationProgress.md` |
| 17 | `AppendEntriesRequest` | `17-AppendEntriesRequest.md` |
| 18 | `AppendEntriesResponse` | `18-AppendEntriesResponse.md` |
| 19 | `ManagedState` | `19-ManagedState.md` |
| 20 | `Snapshot` | `20-Snapshot.md` |
| 21 | `ApplicationEvent` | `21-ApplicationEvent.md` |
| 22 | `EventPosition` | `22-EventPosition.md` |
| 23 | `SinkConfiguration` | `23-SinkConfiguration.md` |
| 24 | `SinkCursor` | `24-SinkCursor.md` |
| 25 | `SinkDeliveryRecord` | `25-SinkDeliveryRecord.md` |
| 26 | `DurabilityWorkRecord` | `26-DurabilityWorkRecord.md` |
| 27 | `DurabilityCompletionRecord` | `27-DurabilityCompletionRecord.md` |
| 28 | `StateWorkRecord` | `28-StateWorkRecord.md` |
| 29 | `StateProgressRecord` | `29-StateProgressRecord.md` |
| 30 | `SnapshotWorkRecord` | `30-SnapshotWorkRecord.md` |
| 31 | `Enums` | `31-Enums.md` |
| 32 | `Physical-Record-Rules` | `32-Physical-Record-Rules.md` |
| 33 | `EventEnvelope` | `33-EventEnvelope.md` |
| 34 | `EventEmitter` | `34-EventEmitter.md` |

Legacy aggregate files `01-Identity-Topology.md` through `04-Event-Sink.md` are navigation/reference summaries only; individual numbered files are authoritative.

`../06-Class-Design/` owns class existence/responsibility. This directory owns fields and record contracts.
