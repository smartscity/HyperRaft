# 05.09 hyperraft-client

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientConfig
├── routing
├── retry
└── control
```

Client imports `io.hyperraft.discovery.NodeDiscovery` to locate Core Nodes; `Node.endpoint()` supplies the shared address. `GroupRouter` owns Group routing. `ClientConfig.transport.provider()` selects the Transport SPI implementation. Registry-backed discovery implementations belong to separate adapter modules; registry settings do not belong to TransportConfig.
