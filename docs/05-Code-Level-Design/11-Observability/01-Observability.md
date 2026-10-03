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

For the Benchmark Baseline phase, the existing Aeron peer transport exposes read-only,
monotonic local counters for `Publication.BACK_PRESSURED` offer results and bounded
outbound-queue rejections. The Server exposes those counters without a new metrics
exporter, wire field, or cross-Agent mutation. Benchmark reports use deltas across
the measurement window and label peer transport pressure separately from Client
or Server write-admission backpressure.
The existing Apply Coordinator also exposes its current number of admitted queued
or active Groups as a read-only gauge for benchmark queue-depth sampling.
