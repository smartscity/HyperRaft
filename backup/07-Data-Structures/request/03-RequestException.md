# RequestException

**Purpose and usage.** Platform failure visible to SDK callers. **Package:** `api.exception`; **module:** `hyperraft-api`. SDK constructs it at completion from a stable error code, RequestStatus, optional leaderHint and safe diagnostic ID; Core and hot Agents pass compact failure data without repeatedly allocating Java exception stacks. See [RequestStatus](02-RequestStatus.md), [public API](../../14-Code-Level-Design/03-Public-API.md) and [client flow](../../flows/01-Client-Connect-Flow.md).

Remote failures use typed bounded wire error data; a Java Exception object is never serialized. A Future terminates once. A timeout or leadership change after admission generally reports UNKNOWN, while late I/O still releases leases and credits. `REJECTED` must be backed by an authoritative check; it cannot mean only that a response was lost.
