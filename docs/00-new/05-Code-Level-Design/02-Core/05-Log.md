# Log

```java
public final class Log {
    public GroupId groupId();
}

public record LogEntry(
        long index,
        long term,
        LogEntryType type,
        byte[] payload
) {}

public enum LogEntryType {
    COMMAND,
    MEMBERSHIP
}
```

Physical encoding and persistence belong to `hyperraft-storage`.
