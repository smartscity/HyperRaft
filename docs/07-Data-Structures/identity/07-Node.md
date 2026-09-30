# Node

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Stable Node identity |
| `endpoint` | `Endpoint` | Yes | Current Node network location |

## Purpose and usage

Runtime container hosting multiple Group replicas and shared bounded Agents. **Domain:** `identity`. **Module:** `hyperraft-core`. **Where used:** [`04-Node-Startup-Flow.md`](../../flows/04-Node-Startup-Flow.md). See the [domain index](00-README.md) for neighboring structures.
