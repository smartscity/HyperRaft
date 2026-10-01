# Dependency Boundary and Rules(todo)
Allowed: `Spring MVC → hyperraft-control → hyperraft-client Control API → HyperRaft Cluster`.

Forbidden: direct dependency on `hyperraft-runtime`, Agents, or mutable Replica/StateMachine objects.

Membership becomes authoritative only through Raft. Routing management does not turn Control Plane into a Data Plane router.
