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
    RTQ[["Real-time Sink Queue"]]
    EQ[["Async Sink Queue"]]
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

All queues are bounded. SPSC is preferred where producer/consumer cardinality permits it.
