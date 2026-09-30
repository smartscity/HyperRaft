# Group

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Stable Group identity |
| `membership` | `Membership` | Yes | Group membership state |
| `membership` | `GroupMembershipConfig` | Yes | Current committed membership configuration |

## Purpose and usage

Independent log, quorum, leadership and application state boundary. **Domain:** `identity`. **Module:** `hyperraft-core`. **Where used:** [`05-Election-Flow.md`](../../flows/05-Election-Flow.md). See the [domain index](00-README.md) for neighboring structures.
