# Membership and Leadership(todo)
Membership operations: add/remove voter, add/promote/remove Learner.
```mermaid
sequenceDiagram
 participant UI as Dashboard/CLI
 participant CP as hyperraft-control
 participant HC as hyperraft-client Control API
 participant L as Group Leader
 UI->>CP: membership operation
 CP->>CP: authorize
 CP->>HC: request
 HC->>L: route
 L->>L: Raft membership protocol
 L-->>HC: committed Configuration
 HC-->>CP: result
 CP-->>UI: result
```
Leadership transfer is requested by Control Plane and executed by Raft; Control Plane never writes `Replica.role`.
