# Publish / Sink Flow

StateAgent forms one immutable runtime output after a new committed Command's `void apply` returns normally. Its type is the frozen Command type, and its position is the original Group/log index with sequence `0`. The result means only Apply completed; no business branch is inferred. The Sink declares accepted Command types through `commandTypes()`; Runtime freezes them in SinkConfiguration. Runtime filters before the bounded queue and durably tracks SKIPPED progress for unselected types. See [output schemas](../07-Data-Structures/event-delivery/00-README.md) and [delivery design](../14-Code-Level-Design/18-Event-Sink-Replay.md).

```mermaid
sequenceDiagram
    autonumber
    participant A as Authorized Sink Config / Registry
    participant RT as RealTimeSinkAgent
    participant DS as Recoverable Output Source / Cursor Store
    participant RA as ReplicaAgent
    participant SA as StateAgent
    participant SM as StateMachine
    participant SPI as MatchPushSink / EventSink SPI
    participant M as Matching Group
    A->>RT: validate versioned commandTypes and SinkConfiguration
    RT->>DS: acquire fenced ownership and load SinkCursor
    DS-->>RT: owner epoch and last contiguous ACK or initial null
    RA->>SA: committed StateWorkRecord
    SA->>SM: void apply(Command)
    SM-->>SA: normal return after business state mutation
    SA->>SA: form one output from frozen Command type, bytes, Group and original log index
    SA->>DS: finalize EventPosition and EventEnvelope
    DS-->>SA: durability or reconstruction boundary satisfied
    DS-->>RT: bounded notification or later cursor rescan
    RT->>DS: scan ordered output after cursor
    DS-->>RT: verified EventPage with pinned or owned handles
    alt output type not in frozen commandTypes
        RT->>RT: mark SKIPPED without creating delivery work
        RT->>DS: checkpoint only when contiguous prefix is complete
    else subscribed output
        RT->>RT: reserve bounded RingBuffer slot and delivery credits
        RT->>SPI: deliver(EventEnvelope with EventPosition)
        SPI->>M: idempotent MatchCommand via GroupClient
        M-->>SPI: confirmed durable result or unknown outcome
        alt confirmed downstream acceptance
            SPI-->>RT: DELIVERY_SUCCESS
            RT->>DS: CAS fenced contiguous SinkCursor checkpoint
        else transient or ambiguous
            SPI-->>RT: retryable or reconcile
            RT->>DS: retain cursor and reconcile before safe replay
        end
        RT->>RT: release handle after async delivery completes
    end
```

## Independent async Kafka path

`AsyncSinkAgent` uses its **own** `SinkConfiguration` and `SinkCursor` to scan the same durable output source. It creates its own transient `SinkDeliveryRecord` and invokes its registered Kafka adapter. Commit Cursor only after the configured Kafka acknowledgement/transaction contract. Retry idempotently; this is not cross-System atomic commit or universal downstream exactly-once.

## Ownership and recovery rules

- A queue notification is optional and transient. On overflow, **defer notification**, retaining the durable source; no hot Agent blocks on Kafka/Matching. Reload Cursor and replay on ownership change.
- Cursor always denotes last **contiguous durably confirmed** event for one `(source Group, sinkId)` and may have a null position before the first delivery; preserve gaps and handle no-output log entries.
- `SinkDeliveryRecord` stays internal; borrowed payload must be pinned/copied before asynchronous delivery escapes the queue slot. Fencing prevents an old owner advancing a newer owner's Cursor.
- Matching persists `EventPosition` deduplication with its own business mutation. Source apply never performs remote side effects; output bytes/profile must remain stable across upgrade, replay and Snapshot boundaries.

**Ordering and handoff:** event positions include a fixed sequence `0`; entries without outputs must not stall cursor progression. Cursor identity includes `(sourceGroupId, sinkId)` and durable state has an ownership fencing generation. The final contiguous checkpoint must not pass a gap merely because a later async delivery returned first. The event source must be replayable before `StateAgent` reports its configured output recovery boundary; external delivery does not participate in source apply or Raft commit. An old owner is denied cursor writes after handoff. The downstream ACK contract must be explicitly documented for each SPI adapter; Matching deduplication and Kafka acknowledgement are distinct guarantees.
