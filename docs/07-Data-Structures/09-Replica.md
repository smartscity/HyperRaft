# Replica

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
