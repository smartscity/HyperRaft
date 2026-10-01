# Group

**Purpose and usage.** Logical Group identity/display name plus its single effective GroupMembership authority. **Package:** `core.topology`; **module:** `hyperraft-core`. ReplicaAgent owns the local mutable projection; control views and NodeDiscovery cannot mutate its membership. See [membership design](../../14-Code-Level-Design/07-Membership-Transfer-Algorithm.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Stable Group identity |
| `groupName` | `String` | Yes | Human-readable display name; never a consensus identity |
| `membership` | `GroupMembership` | Yes | One authoritative effective membership rule and its configuration-log position |

## Purpose and usage

Independent log, quorum, leadership and application state boundary. **Package:** `core.topology`; **module:** `hyperraft-core`. The Group owner creates this logical object; its ReplicaAgent alone changes the effective membership view through validated Raft transitions. Bootstrap members never overwrite a restored rule. See [GroupMembership](../consensus/14-GroupMembership.md), the [election flow](../../flows/05-Election-Flow.md) and the [domain index](00-README.md).
