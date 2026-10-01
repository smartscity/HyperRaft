# Sink

```java
public interface Sink {
    String sinkId();
}

public interface RealTimeSink extends Sink {
}

public interface AsyncSink extends Sink {
}
```

Delivery execution belongs to Runtime.
