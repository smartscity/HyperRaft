# 05.09 hyperraft-client

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientConfig
├── routing
│   └── LeaderLocator
├── retry
└── control
```

Client `LeaderLocator` resolves `GroupId -> Leader Endpoint`; cache and refresh are implementation details. The Control Plane supplies the Group's current `ClusterId` separately for `MessageHeader`, so the Client remains able to address multiple Clusters. `io.hyperraft.discovery.NodeDiscovery` resolves Node addresses and does not select the Group Leader. Client does not consume desired Placement as current Membership. `ClientConfig.transport.provider()` selects the Transport SPI implementation. Registry-backed discovery implementations belong to separate adapter modules; registry settings do not belong to TransportConfig.
