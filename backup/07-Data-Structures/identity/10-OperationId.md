# OperationId

**Purpose and usage.** Stable identity of one durable control operation across HTTP calls, Client retries and reconciliation. **Package:** `api.identity`; **module:** `hyperraft-api`. The Control Plane mints it at idempotent registration; Runtime/Core may carry it only as an opaque association with a validated Group membership transition. It survives retries and restart until the operation's retention policy expires. See [control-plane design](../../14-Code-Level-Design/19-Control-Plane.md) and [membership transition](../../14-Code-Level-Design/07-Membership-Transfer-Algorithm.md).

| Field | Type | Constraint |
|---|---|---|
| `value` | `String` | Stable nonempty operation identity within the control namespace; encoding/version policy must remain compatible with persisted operation records |

`OperationId` is not Header.requestId, electionId, an IdempotencyKey or a transport session generation. It does not itself grant authority, prove completion or change GroupMembership.
