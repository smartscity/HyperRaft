# Control Plane UML

```mermaid
flowchart LR
 DASH["Dashboard"] -->|HTTPS / REST| API["Admin API"]
 CLI["HyperRaft CLI"] -->|HTTPS / REST| API
 subgraph CP["hyperraft-control"]
  API --> SERVICE["Control Service"] --> AUTH["Authorization"] --> CLIENT["hyperraft-client Control API"]
 end
 CLIENT -->|Aeron UDP Client Protocol| CLUSTER["HyperRaft Cluster"]
```
