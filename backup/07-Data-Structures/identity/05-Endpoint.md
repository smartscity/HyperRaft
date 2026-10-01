# Endpoint

| Field | Type | Required | Description |
|---|---|---|---|
| `host` | `String` | Yes | DNS name or IP address |
| `port` | `int` | Yes | HyperRaft communication port |

## Purpose and usage

Transport reachability value returned by discovery; not voting authority. **Domain:** `identity`. **Module:** `hyperraft-api`. **Where used:** [`01-Client-Connect-Flow.md`](../../flows/01-Client-Connect-Flow.md). See the [domain index](00-README.md) for neighboring structures.
