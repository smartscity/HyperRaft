# Identity

```java
public record ClusterId(long value) {}
public record NodeId(long value) {}
public record GroupId(long value) {}
public record SnapshotId(String value) {}
```

All identity types are immutable and strongly typed.
