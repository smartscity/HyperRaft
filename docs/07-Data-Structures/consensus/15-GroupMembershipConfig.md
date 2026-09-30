# GroupMembershipConfig

**Purpose and usage.** One immutable **per-Group member list**, not general runtime settings. Used as stable membership or as each side of a joint transition. **Module:** `hyperraft-core`; `hyperraft-api` can expose a read-only DTO. See `14-Membership.md` and `../../flows/05-Election-Flow.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `voters` | immutable `Set<NodeId>` | Yes | Hosting nodes whose Group replica has voting rights |
| `learners` | immutable `Set<NodeId>` | Yes | Non-voting replicas, eligible to catch up before promotion |

Validate non-null defensive immutable copies, disjoint members and unique NodeId identities. A stable Group requires a valid nonempty voter set; joint transitions enforce both previous and next membership rules. One Replica per Group per Node. NodeDiscovery resolves endpoints but does not modify membership. Bootstrap values never override authoritative replicated configuration.
