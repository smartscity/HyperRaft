# Command

**Purpose and usage.** Business-supplied deterministic write input for SDK admission and StateMachine.apply. **Package:** `api.application`; **module:** `hyperraft-api`. The caller owns it until admission captures an immutable encoded snapshot; Runtime owns the replicated Bytes until all consumers release their leases. See [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | `C` | Yes | Opaque application command data |
| `idempotencyIdentity` | `IdempotencyKey?` | No | Optional idempotency identity |

## Purpose and usage

Replicated deterministic state-transition input submitted by business SDK. **Domain:** `application`. **Package:** `api.application`; **module:** `hyperraft-api`. SDK/business provides it; Codec converts an immutable or admission-owned snapshot to Bytes before replication. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

The canonical command digest excludes Header, IP, trace and receive time. Non-null idempotency identity is unavailable in MVP0 and rejected before admission; full v1 deduplication uses the original LogPosition.
