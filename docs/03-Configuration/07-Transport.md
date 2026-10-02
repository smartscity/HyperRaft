# Transport

## Goal

Keep Transport pluggable while avoiding premature public tuning.

## SPI

Keep:

See the exact generic [Transport SPI](../05-Code-Level-Design/06-Transport/01-SPI.md).

Do not remove:

```text
<C extends TransportConfig>
```

Each Transport provider owns its concrete typed configuration.

The Client passes the selected `TransportConfig` directly at creation; no Client configuration wrapper is needed. `ConnectionManager` establishes and caches connections at Client startup through `TransportClient.connect(Endpoint)`. Request sending uses an existing `Connection`, and Aeron stream/MTU settings remain local Transport configuration rather than registry data.

## First Version

Aeron is the first Transport implementation.

Ordinary Spring Boot configuration does not need to expose:

```text
clientStreamId
peerStreamId
mtuLength
```

These remain internal defaults initially.

If future operational evidence requires tuning, expose them through an advanced configuration surface.

## Boundary

Transport does not own:

```text
Cluster placement
Group placement
Membership
Leader election
Node discovery
business routing
```
