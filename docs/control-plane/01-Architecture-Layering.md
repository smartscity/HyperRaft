# Control Plane Architecture and Layering
```mermaid
flowchart LR
 DASH["Dashboard"] -->|"HTTPS / REST"| API["Admin API / Spring MVC"]
 CLI["CLI"] -->|"HTTPS / REST"| API
 API --> S["Control Service"] --> A["Authorization"] --> C["hyperraft-client Control API"] -->|"Aeron UDP"| HR["HyperRaft Cluster"]
```
This is the **single owner** of the Control Plane request sequence; no duplicate Control Plane flow exists in `../flows/`.

Layering: `Controller → Control Service → Authorization → Control Domain Capability → hyperraft-client Control API`.

Controller owns HTTP mapping/validation/error mapping only. Raft protocol logic remains outside Control Plane.
