# Agent and Queue UML

```mermaid
flowchart LR
    RA["ReplicaAgent"]
    SA["StateAgent"]
    STA["StorageAgent"]
    SPA["SnapshotAgent"]
    RSA["RealTimeSinkAgent"]
    ASA["AsyncSinkAgent"]
    AA["ArchiveAgent"]

    DQ[["Durability Queue"]]
    DCQ[["Durability Completion Queue"]]
    SQ[["State Work Queue"]]
    SPQ[["State Progress Queue"]]
    SNQ[["Snapshot Queue"]]
    SNPQ[["Snapshot Persist Queue"]]
    RTQ[["Real-time Notification Queue"]]
    EQ[["Async Notification Queue"]]
    AQ[["Archive Queue"]]

    RA --> DQ --> STA
    STA --> DCQ --> RA
    RA --> SQ --> SA
    SA --> SPQ --> RA
    SA --> SNQ --> SPA
    SPA --> SNPQ --> STA
    SA --> RTQ --> RSA
    SA --> EQ --> ASA
    SPA --> AQ --> AA
```

All queues are bounded. SPSC is preferred where producer/consumer cardinality permits it. Sink notification queues are optional acceleration paths after an event becomes durable or provably reconstructible; agents rescan the source from their durable Cursors when notification is deferred.
