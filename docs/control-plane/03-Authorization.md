# Authorization(todo)
Management authority is independent from Raft Replica Role.
```text
Authentication → Principal → Role → Permission → Operation
```
| Permission | Example |
|---|---|
| `cluster.read` | inspect Cluster |
| `node.drain` | drain Node |
| `membership.change` | change voter/learner |
| `leadership.transfer` | transfer Leader |
| `snapshot.trigger` | trigger Snapshot |
| `routing.manage` | manage routing |
| `release.manage` | manage rollout |
| `diagnostics.read` | inspect diagnostics |
