# RequestStatus

**Purpose and usage.** Certainty of a failed request attempt, not a generic operation lifecycle. **Package:** `api.request`; **module:** `hyperraft-api`. The SDK completion boundary includes it in RequestException after receiving a verified platform failure or exhausting a request budget. See [RequestException](03-RequestException.md) and [public API](../../14-Code-Level-Design/03-Public-API.md).

| Value | Meaning |
|---|---|
| `NOT_ACCEPTED` | This attempt is confirmed not admitted; earlier attempts using the same business key may still have executed |
| `REJECTED` | An authoritative admission, protocol or idempotency check rejected this attempt; ordinary business branching is not included |
| `UNKNOWN` | Execution may have committed and/or applied; no rollback claim and no unsafe automatic replay |

Normal successful completion is represented by LogPosition, not by another RequestStatus value.
