# Identity and Topology Data Structures

## Identity Value Objects

| Type | Underlying Type | Description |
|---|---|---|
| `ClusterId` | TBD | Stable Cluster identity |
| `NodeId` | TBD | Stable Node identity |
| `GroupId` | TBD | Stable Group identity |
| `SinkId` | TBD | Stable configured Sink identity |

## Cluster

| Field | Type | Required | Description |
|---|---|---|---|
| `clusterId` | `ClusterId` | Yes | Stable HyperRaft Cluster identity |
| `nodes` | logical collection | Yes | Nodes known to the Cluster |
| `groups` | logical collection | Yes | Logical Raft Groups in the Cluster |

## Endpoint

| Field | Type | Required | Description |
|---|---|---|---|
| `host` | `String` | Yes | DNS name or IP address |
| `port` | `int` | Yes | HyperRaft communication port |

## Node

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Stable Node identity |
| `endpoint` | `Endpoint` | Yes | Current Node network location |

## Group

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Stable Group identity |
| `membership` | `Membership` | Yes | Group membership state |
| `configuration` | `Configuration` | Yes | Current committed membership configuration |

## Replica

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Owning Group |
| `nodeId` | `NodeId` | Yes | Local Node |
| `role` | `Role` | Yes | Current Replica role |
| `currentTerm` | `long` | Yes | Latest Raft term known locally |
| `votedFor` | `NodeId?` | No | Node voted for in current term |
| `log` | `Log` | Yes | Local Group Log |
| `commitIndex` | `long` | Yes | Highest committed Log index known locally |
| `appliedIndex` | `long` | Yes | Highest committed Log index applied locally |
