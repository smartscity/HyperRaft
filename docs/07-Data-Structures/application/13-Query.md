# Query

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | TBD | Yes | Opaque application query data |
| `consistency` | TBD | Yes | Requested read consistency |

## Purpose and usage

Read-only business request executed after the selected consistency barrier. **Domain:** `application`. **Module:** `hyperraft-api`. **Where used:** [`03-Read-Flow.md`](../../flows/03-Read-Flow.md). See the [domain index](00-README.md) for neighboring structures.
