# SPI

```java
// io.hyperraft.transport.spi
import io.hyperraft.core.endpoint.Endpoint;

public interface TransportConfig {
    String provider();
}

public interface TransportProvider<C extends TransportConfig> {
    String name();
    TransportClient createClient(C config);
    TransportServer createServer(Endpoint endpoint, C config);
}
```

`TransportConfig.provider()` selects the one active provider by `name()`. `ServiceLoader` discovers provider implementations; Client and Server require one name match. Because their config fields have the `TransportConfig` static type, the selected generic provider is invoked through one localized cast at assembly. A concrete config type mismatch fails creation before traffic starts. If Client and Server coexist in one process, their provider names must match; a second provider cannot be activated concurrently. Implementations retain strongly typed config records. `Endpoint` is `io.hyperraft.core.endpoint.Endpoint`; the SPI config carries no registry/discovery settings or property map.
