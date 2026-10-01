# SPI

```java
// io.hyperraft.transport.spi
public interface TransportConfig {
    String provider();
}

public interface TransportProvider {
    String name();
    boolean supports(TransportConfig config);
    TransportClient createClient(TransportConfig config);
    TransportServer createServer(TransportConfig config);
}
```

`TransportConfig.provider()` selects a provider by `name()`. Client and Server load `ServiceLoader<TransportProvider>`, require a unique name match and `supports(config)`, then call `createClient(config)` or `createServer(config)` directly with `TransportConfig`. Missing, duplicate-name, or unsupported provider/config pairings fail startup. Implementations retain their own strongly typed config records. The SPI config carries no registry/discovery settings and does not define an Endpoint or property map.
