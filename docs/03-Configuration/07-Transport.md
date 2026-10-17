# Transport configuration

`TransportConfig` is the peer provider's typed configuration boundary. The
current `AeronTransportConfig` selects provider name `"aeron"` and carries
Aeron directory, embedded-driver choice, stream IDs, outbound capacity,
send timeout and related adapter values. The selected
`PeerTransportProvider<AeronTransportConfig>` creates one peer transport from
the local Core `Endpoint`; Server supplies it a shared executor at start.
Aeron Client RPC is assembled separately by Client and Server.

Transport does not own Cluster or Group placement, effective Membership,
leader election, Discovery topology, Client routing, or StateMachine work.
The current Client builder takes `AeronTransportConfig` directly. The Spring
adapter binds its documented `hyperraft.transport.*` subset; other
configurations use the Java config record. Wire codec versions and payload
limits are owned by the Transport codec design. No tuning property or
provider is added by this documentation alignment. Business encoding is selected
separately through [application Codec configuration](12-Application-Codec.md).

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

The Client passes the selected `TransportConfig` and its application `PayloadCodec<?>` registrations directly at creation; no Client configuration wrapper is needed. `ConnectionManager` establishes and caches connections at Client startup through `TransportClient.connect(Endpoint)` and binds one `RpcClient` to each. RPC encodes Request/Response and matches `requestId`; the existing `Connection` only sends and receives complete `byte[]` messages. Application codecs are protocol assembly inputs, never TransportConfig or Registry fields. Aeron stream/MTU settings remain local Transport configuration rather than registry data.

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

</details>
