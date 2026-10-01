# Control Plane Architecture and Layering

**Single owner** of Control Plane generic request orchestration. The Controller owns HTTP mapping and input validation; Control Service owns authorized operation orchestration, not Raft state transitions.

```mermaid
flowchart LR
    DASH[Dashboard] -->|HTTPS REST| API[Admin API]
    CLI[CLI] -->|HTTPS REST| API
    API --> AUTH[Authentication and Authorization]
    AUTH --> CS[Control Service]
    CS <--> OPS[(Persistent Operation Store)]
    CS --> SDK[hyperraft-client Control API]
    SDK -->|Aeron UDP Client Protocol| HR[HyperRaft Cluster]
```

```mermaid
sequenceDiagram
    participant U as Dashboard or CLI
    participant API as Admin API
    participant AUTH as Authentication and Authorization
    participant CS as Control Service
    participant OS as Operation Store
    participant SDK as HyperRaft Client Control API
    participant HR as HyperRaft Group
    U->>API: HTTPS REST request with idempotency key
    API->>AUTH: authenticate and authorize request
    alt denied
        AUTH-->>API: denied
        API-->>U: HTTP 401 or 403
    else authorized
        AUTH-->>API: authorized principal
        API->>CS: validated operation request
        CS->>OS: register idempotent operation
        OS-->>CS: operationId
        CS-->>API: accepted with operationId
        API-->>U: HTTP 202 and operationId
        alt membership change
            CS->>SDK: changeMembership(expectedConfigurationLogIndex, operationId, change)
            SDK->>HR: Request with Header + MembershipChange body
            HR->>HR: validate effective GroupMembership and expected index, execute Raft transition
        else other authorized operation
            CS->>SDK: execute typed control operation with operationId
            SDK->>HR: Request with Header + operation body
        end
        alt confirmed outcome
            HR-->>SDK: Response with ControlOperationResult
            SDK-->>CS: result tied to original operationId
            CS->>OS: mark operation confirmed
        else ambiguous outcome
            SDK-->>CS: timeout or unknown outcome
            CS->>OS: mark RECONCILING
            CS->>SDK: query authoritative operation evidence and Group state
            SDK-->>CS: operation evidence, MembershipView or unavailable
            alt evidence proves this operation completed or was rejected
                CS->>OS: CAS confirmed outcome for original operationId
            else state merely matches target or evidence unavailable
                CS->>OS: remain RECONCILING, schedule bounded same-identity check
            end
        end
        U->>API: get operation by operationId
        API->>AUTH: authorize status query
        AUTH-->>API: allowed
        API->>CS: lookup operation
        CS->>OS: load current status
        OS-->>CS: operation status
        CS-->>API: status
        API-->>U: HTTP response
    end
```

Membership mutation, Leadership Transfer and Node Drain must defer to their own atomic designs. Operations persist status even when the originating HTTP request has returned.
