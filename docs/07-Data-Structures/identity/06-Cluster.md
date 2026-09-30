# Cluster

| Field | Type | Required | Description |
|---|---|---|---|
| `clusterId` | `ClusterId` | Yes | Stable HyperRaft Cluster identity |
| `nodes` | logical collection | Yes | Nodes known to Cluster |
| `groups` | logical collection | Yes | Logical Raft Groups |

## Purpose and usage

Cluster-level topology and deployment container; individual Groups elect independently. **Domain:** `identity`. **Module:** `hyperraft-core`. **Where used:** [`04-Node-Startup-Flow.md`](../../flows/04-Node-Startup-Flow.md). See the [domain index](00-README.md) for neighboring structures.
