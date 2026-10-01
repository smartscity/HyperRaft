# Persistent Operation State

**Purpose:** recoverable, idempotent Control Plane orchestration. The Operation Store is Control Plane persistence, **not** the Group Raft Log, and persists request idempotency key, principal/audit, target Group/Node, requested change, `operationId`, expected configuration index, created/updated timestamps, status and observed authoritative result.

```text
ACCEPTED → RUNNING → SUCCEEDED
                  ↘ FAILED
                  ↘ RECONCILING → SUCCEEDED / FAILED / RUNNING
```

A network timeout is **RECONCILING**, never inferred failure/success. Check authoritative Group state and the original idempotency operation before retry. Limit retries and preserve history for operator diagnostics. For long-running releases, membership changes, node drain and snapshot requests, return HTTP 202 with `operationId`; poll status through authorized HTTPS REST. Synchronous validation errors can return 4xx before registration. Ownership of concrete member/transfer protocols remains with their respective designs.
