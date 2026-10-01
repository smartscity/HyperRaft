# Data Structures — Domain Ownership

Each linked file is the **only field-level source of truth**. Directories follow bounded contexts; operational algorithms belong to protocol/design documents, not these value definitions.

| Domain | Types | Owner module | Main usage |
|---|---|---|---|
| [identity](identity/00-README.md) | IDs, Endpoint, Cluster/Node/Group/Replica | `hyperraft-api` IDs; `hyperraft-core` topology | startup, discovery, routing |
| [consensus](consensus/00-README.md) | Log, membership, replication messages/progress | `hyperraft-core` (Codec owns wire layout) | election, replication, transfer |
| [application](application/00-README.md) | Command, Query, Result, StateMachine | `hyperraft-api` SPI; runtime executes | write/apply/read |
| [snapshot](snapshot/00-README.md) | business Snapshot, Runtime SnapshotMetadata, SnapshotWorkRecord | `hyperraft-api` business value; `hyperraft-runtime` metadata/work record | capture/recovery |
| [event-delivery](event-delivery/00-README.md) | EventPosition, EventEnvelope, Sink configuration/cursor/delivery | `hyperraft-api` read-only output contracts; `hyperraft-sink` execution | publish/replay |
| [runtime](runtime/00-README.md) | Agent handoff records, enum/rules | `hyperraft-runtime` | bounded cross-agent queues |
| [data](data/00-README.md) | Borrowed read-only Bytes view | `hyperraft-api` contract; Codec physical adapter | Log payload boundary |
| [message](message/00-README.md) | Header, Request, Response | `hyperraft-api` logical contract | peer/client correlation |
| [request](request/00-README.md) | LogPosition and request failure certainty | `hyperraft-api` | SDK completion |

See also [`../flows/00-README.md`](../flows/00-README.md) and [`../06-Class-Design/00-README.md`](../06-Class-Design/00-README.md). Legacy flat files moved into their domains; **delete** the old paths according to `PATCH-README.md`. Do not retain navigation-only aggregate schemas.
