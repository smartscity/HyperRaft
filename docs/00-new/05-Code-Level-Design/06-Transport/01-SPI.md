# SPI

```java
// io.hyperraft.transport.spi
public interface TransportConfig {
}

public interface TransportProvider<C extends TransportConfig> {
    String name();
    TransportClient createClient(C config);
    TransportServer createServer(C config);
}
```

`TransportConfig` is only the marker for an implementation's strongly typed settings. It carries no registry/discovery configuration and does not define an Endpoint. Provider/config compatibility is checked before creating a client or server; an unsupported pairing fails configuration rather than falling back to a property map.
