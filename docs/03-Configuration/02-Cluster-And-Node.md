# Cluster And Node

## Goal

Define the stable deployment identity used by HyperRaft.

## Cluster

A Cluster is the placement and failure-domain boundary for Groups.

Example identifiers:

```text
PROD-ZH-HNB-01
PROD-HK-03
PROD-SG-01
```

Recommended Core value object:

```java
public record ClusterId(
        String value
) {
}
```

`ClusterId` is a stable identity, not a mutable display name.

A Group belongs to exactly one Cluster at a time.

All Replicas of that Group must be hosted by Nodes inside that Cluster.

## Node

A Node represents one HyperRaft process/runtime host.

```text
Node
├── NodeId
└── Endpoint
```

Example:

```text
NodeId   = 1
Endpoint = 127.0.0.1:8001
```

Node identity must be resolved before Transport starts.

The source may be:

```text
application.yml
environment variables
command line
container metadata
future configuration-center adapter
```

Core only consumes the final `Node`.

`HyperRaftDiscovery.registry()` publishes Cluster-to-Node topology, Node Endpoints, and Transport provider names as an immutable snapshot. Client startup establishes connections for those registered Endpoints through `ConnectionManager` and `TransportClient.connect(endpoint)`. Group assignment and per-Group Replica roles are dynamic Client Router state, not Node or Registry fields. A Group can change its current Cluster without changing the meaning of `Node` or embedding a connection in the Registry.

## Important Boundary

Node does not own a global Raft role.

Do not model:

```text
Node-1 = Leader
Node-2 = Follower
```

Correct model:

```text
Node-1
├── Group-1001 Replica -> LEADER
├── Group-1002 Replica -> FOLLOWER
└── Group-1003 Replica -> LEARNER
```
