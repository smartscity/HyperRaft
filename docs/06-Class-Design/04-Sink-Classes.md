# Sink Classes

## Sink Classes

`Sink` consumes deterministic output produced after committed StateMachine execution.

`RealTimeSink` is a low-latency delivery adapter. A typical implementation is `MatchPushSink`, which converts a committed Account Event into a new Command sent through `hyperraft-client` to an independent Matching Cluster.

`AsyncSink` is a throughput/retry-oriented adapter such as Kafka publishing.

A Sink is never a Follower/Replica of the source Group and cannot mutate the source Group authoritative State.

## Package Placement

```text
hyperraft-sink
├── spi/
├── realtime/
└── adapter/
    └── kafka/
```

`RealTimeSinkAgent` is the low-latency delivery runtime. `MatchPushSink` is an adapter/use-case implementation that sends a new Command to an independent Matching Cluster; Matching itself is not a Sink and not a source Replica.
