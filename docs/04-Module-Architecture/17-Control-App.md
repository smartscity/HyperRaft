# 04.17 hyperraft-control-app

## Responsibility

Owns deployment assembly and the standalone process entry point for the
optional Control Plane. It loads bounded JSON deployment configuration,
resolves API key and TLS keystore secrets from named environment variables,
constructs a single bounded Aeron `ControlClient`, and starts
`ControlProcess`. The Control process remains independent of Raft Server
lifecycle.

## Boundary

This is the outermost adapter. It may depend on `hyperraft-control-plane`,
`hyperraft-client`, `hyperraft-discovery`, `hyperraft-transport-aeron`, and
Jackson. No production module depends on this app. It owns no Raft algorithm,
Membership transition, Routing state, or Rebalance decision. It does not
embed an Aeron media driver, create a pool per Group, or expose credentials
through the Admin API.

The configuration file lists stable Cluster/Node/Group identities and
endpoints. The deployer explicitly attests whether the Group list is complete;
the current Discovery Registry cannot verify it. The app holds one local
metadata directory lock through `ControlProcess`. Shutdown closes the Admin
listener, Control worker lane, Rebalance worker lane, Client endpoint, and
audit sink in reverse ownership order.

## Dependency direction

```text
hyperraft-control-app
    -> hyperraft-control-plane
    -> hyperraft-client
    -> hyperraft-discovery
    -> hyperraft-transport-aeron
```

The first arrow is application assembly; the other three are direct
deployment inputs. The full canonical list is in
[13-Package-Map.md](13-Package-Map.md). The external schema is in
[10-Control-Plane.md](../03-Configuration/10-Control-Plane.md).
