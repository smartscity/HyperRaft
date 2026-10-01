# 04.07 hyperraft-transport-aeron

## Responsibility

Default Aeron implementation of `hyperraft-transport`.

## Scope

```text
Aeron Publication
Aeron Subscription
Channel / Stream mapping
Aeron TransportProvider
Client transport
Raft peer transport
Transport-specific codec integration
```

Aeron-specific APIs must not leak into Core, Consensus, Runtime, or Client public APIs.
