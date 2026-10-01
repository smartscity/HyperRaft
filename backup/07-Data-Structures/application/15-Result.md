# Result<R>

**Purpose and usage.** Business query result, distinct from `api.message.Response<T>` and platform failure. **Package:** `api.application`; **module:** `hyperraft-api`. Business StateMachine returns it from read-only query; StateAgent transfers an owned, stable result to the SDK. See [StateMachine](16-StateMachine.md), [read flow](../../flows/03-Read-Flow.md) and [Response envelope](../message/03-Response.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `code` | `String` | Yes | Registered business result code, not a transport/platform error |
| `payload` | `R` | Depends | Business result value with caller-valid ownership |

`Result` preserves the prior business code/payload meaning. A query must not expose mutable State, a borrowed Bytes view or an about-to-be-reused ring slot. The SDK `QueryResult` exists only when it adds observed applied index or consistency metadata; its business field is named `result`.
