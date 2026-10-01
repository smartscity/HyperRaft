# Observability Types

```java
public interface Counter {

    void increment();

    void add(long delta);
}

public interface Gauge {

    void set(long value);
}

public interface Histogram {

    void record(long value);
}

public interface MetricsRegistry {

    Counter counter(
            String name,
            Map<String, String> labels);

    Gauge gauge(
            String name,
            Map<String, String> labels);

    Histogram histogram(
            String name,
            Map<String, String> labels);
}

public interface HttpMetricsExporter {

    void start();

    void stop();

    int port();
}

public enum HealthStatus {
    UP,
    DEGRADED,
    DOWN
}

// io.hyperraft.observability
public record ObservabilityConfig(
        boolean metricsEnabled,
        int metricsPort
) {}
```

`Map<String, String>` is retained for metric labels because labels are naturally string key/value dimensions.

`DiagnosticSnapshot` is not retained for now. Diagnostics should be modeled later when concrete diagnostic data and structure are defined.
