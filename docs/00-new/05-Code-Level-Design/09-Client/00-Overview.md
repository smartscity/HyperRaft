# 05.09 hyperraft-client

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientConfig
├── discovery
│   ├── NodeDiscovery
│   └── ConfigNodeDiscovery
├── routing
├── retry
├── session
└── control
```

`NodeDiscovery` locates Core Nodes, `Node.endpoint()` supplies the shared address, and `ClientConfig.transport` carries the selected Transport SPI implementation's typed configuration. Registry-backed discovery implementations may be added in `discovery` later; registry settings do not belong to TransportConfig.
