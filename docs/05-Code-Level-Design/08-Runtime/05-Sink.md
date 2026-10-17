# Sink Contracts

Status: future design only. No Core or Runtime Sink API or delivery runtime
is implemented. The [approved Observability exceptions](../../observability/07-Acceptance-Status.md)
retain reserved Sink identities; they do not authorize implementing this proposal.

```java
// io.hyperraft.runtime.sink
public interface Sink {
    String sinkId();
}

public interface RealTimeSink extends Sink {
}

public interface AsyncSink extends Sink {
}
```

Sink is an optional Runtime delivery integration. It is not part of Raft Core or StateMachine apply. After apply, Runtime derives Command Derived Output and hands Delivery Records to `SinkRuntime`; the [Sink flow](../../06-Core-Flows/14-Sink-Delivery-And-Replay-Flow.md) owns ordering, retry, and replay.
