# SPI

```java
public interface TransportProvider {
    String name();
    TransportClient createClient(TransportConfig config);
    TransportServer createServer(TransportConfig config);
}

public record TransportConfig(
        Map<String, String> properties
) {}
```
