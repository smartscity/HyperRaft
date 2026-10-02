# Transport

## Goal

Keep Transport pluggable while avoiding premature public tuning.

## SPI

Keep:

```java
public interface TransportProvider<C extends TransportConfig> {
}
```

Do not remove:

```text
<C extends TransportConfig>
```

Each Transport provider owns its concrete typed configuration.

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
