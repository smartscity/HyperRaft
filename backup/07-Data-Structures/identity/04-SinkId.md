# SinkId

**Purpose and usage.** Stable logical Sink identity for delivery registration and cursor recovery. **Package:** `api.identity`; **module:** `hyperraft-api`. Application configuration supplies it; Sink runtime validates and retains it across replay. Immutable per registration identity. See [delivery flow](../../flows/08-Publish-Sink-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `value` | `String` | Yes | Stable configured Sink identity |

## Purpose and usage

Identifies independent destination delivery progress and configuration. **Domain:** `identity`. **Package:** `api.identity`; **module:** `hyperraft-api`. Immutable value supplied by configuration or validated protocol input; valid for the identity lifetime. **Where used:** [`08-Publish-Sink-Flow.md`](../../flows/08-Publish-Sink-Flow.md). See the [domain index](00-README.md) for neighboring structures.

Identity value is 1..128 UTF-8 bytes, with no implicit case normalization. It is never inferred from Endpoint/IP or reused as a requestId. See [identity format constraints](../../14-Code-Level-Design/26-Supporting-Types.md).
