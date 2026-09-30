# HyperRaft Client Architecture

## 2. Client Architecture

HyperRaft exposes one Client SDK with two API surfaces.

```mermaid
flowchart TB
    SDK["hyperraft-client SDK"]

    BIZ["Business API<br/>submit(Command)<br/>query(Query)"]
    CTRL["Control API<br/>Leadership / Membership<br/>Snapshot / Release / Inspect"]

    AUTH["Authorization<br/>Principal → Role → Permission"]

    CORE["Client Core<br/>Routing / Discovery<br/>Transport / Timeout / Retry"]

    SDK --> BIZ
    SDK --> CTRL

    BIZ --> CORE
    CTRL --> AUTH
    AUTH --> CORE
```

### Business API

Business API is intentionally narrow:

```text
submit(Command)
query(Query)
```

Normal business applications do not receive management permissions.

### Control API

Control API provides HyperRaft management capabilities such as:

- transfer leadership;
- add/remove voter;
- add/promote/remove Learner;
- trigger Snapshot;
- inspect Cluster / Node / Group;
- routing management;
- release management;
- diagnostics.

Control API access requires authorization.

### Authorization

Management authority is not determined by which SDK artifact is used.

It is determined by the authenticated identity and granted permissions.

```text
Request
→ Authentication
→ Principal
→ Role
→ Permission
→ Authorization
→ Operation
```

Roles group permissions.

Permissions authorize concrete operations.

The exact authentication mechanism and permission catalog are owned by the Control Plane security design.
