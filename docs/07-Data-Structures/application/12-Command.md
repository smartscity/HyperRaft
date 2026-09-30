# Command

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | TBD | Yes | Opaque application command data |
| `idempotencyIdentity` | TBD | No | Optional idempotency identity |

## Purpose and usage

Replicated deterministic state-transition input submitted by business SDK. **Domain:** `application`. **Module:** `hyperraft-api`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.
