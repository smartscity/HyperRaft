# Control Plane Architecture and Layering
```mermaid
flowchart LR
 DASH["Dashboard"] -->|"HTTPS / REST"| API["Admin API / Spring MVC"]
 CLI["CLI"] -->|"HTTPS / REST"| API
 API --> S["Control Service"] --> A["Authorization"] --> C["hyperraft-client Control API"] -->|"Aeron UDP"| HR["HyperRaft Cluster"]
```
Layering: `Controller → Control Service → Authorization → Control Domain Capability → hyperraft-client Control API`.

Controller owns HTTP mapping/validation/error mapping only. Raft protocol logic remains outside Control Plane.
