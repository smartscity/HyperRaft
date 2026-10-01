# 04.12 hyperraft-control-plane

## Responsibility

Independent operational management plane.

## Scope

```text
Admin API
CLI support
Dashboard backend
Cluster management
Node management
Group management
Membership operations
Leadership operations
Diagnostics
```

Downstream access:

```text
Control Plane
    -> HyperRaft Client
    -> hyperraft-transport
    -> Server
```
