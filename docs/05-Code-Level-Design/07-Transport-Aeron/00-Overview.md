# 05.07 hyperraft-transport-aeron

```text
io.hyperraft.transport.aeron
├── spi
├── config
├── client
├── server
└── peer
```

`AeronConnection` adapts native Publication/Subscription communication to complete-message `byte[]` send/receive. The shared [RPC codec](../06-Transport/03-Message-Codec-Handler.md) belongs to `hyperraft-transport`, not to the Aeron adapter.
