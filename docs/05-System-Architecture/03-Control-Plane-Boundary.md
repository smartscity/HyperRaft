# HyperRaft Control Plane Boundary

## 4. Control Plane

`hyperraft-control` is the HyperRaft management product.

It provides Dashboard, Admin API, CLI backend, and operational workflows.

```mermaid
flowchart LR
    DASH["Dashboard"]
    CLI["HyperRaft CLI"]

    subgraph CP["hyperraft-control Process"]
        ADMIN["Admin API<br/>Spring MVC"]
        SERVICE["Control Service"]
        CLIENT["hyperraft-client<br/>Control API"]
        AUTH["Authorization"]

        ADMIN -->|"Java API"| SERVICE
        SERVICE --> AUTH
        AUTH -->|"Authorized Operation"| CLIENT
    end

    subgraph CL["HyperRaft Cluster"]
        A["Node A"]
        B["Node B"]
        C["Node C"]
    end

    DASH -->|"HTTPS / REST"| ADMIN
    CLI -->|"HTTPS / REST"| ADMIN

    CLIENT -->|"Aeron UDP<br/>Client Protocol"| A
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| B
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| C
```

Control Plane capabilities include:

| Capability | Examples |
|---|---|
| Dashboard | Cluster / Node / Group status |
| Cluster Management | Cluster inspection and configuration |
| Node Management | inspect / drain / operational actions |
| Group Management | create / inspect / lifecycle |
| Membership | voter / learner changes |
| Leadership | transfer leadership |
| Release Management | version / rollout / desired release state |
| Routing Management | routing version / topology |
| Snapshot Management | trigger / inspect |
| Diagnostics | runtime / storage / recovery inspection |
| Observability | metrics and health views |

Control Plane does not depend on HyperRaft Runtime internals.
