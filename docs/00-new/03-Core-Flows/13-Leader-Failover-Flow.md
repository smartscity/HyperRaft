# Leader Failover Flow

## Goal

Validate continuity after Leader loss.

```mermaid
sequenceDiagram
    participant C as Client
    participant L1 as Old Leader
    participant F1 as Follower A
    participant F2 as Follower B
    participant L2 as New Leader
    participant GR as GroupRouter

    L1--xF1: unavailable
    L1--xF2: unavailable

    F1->>F1: election timeout
    F1->>F2: Request<Vote>
    F2-->>F1: VoteResult
    F1->>L2: become Leader

    C->>L1: request
    L1--xC: failure / NOT_LEADER
    C->>GR: refresh route
    GR-->>C: New Leader endpoint
    C->>L2: retry
```
