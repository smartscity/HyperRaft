# Log

```java
public final class Log {
    public GroupId groupId();
}

public record LogEntry(
        long index,
        long term,
        LogEntryKind kind,
        byte[] payload
) {}

public enum LogEntryKind {
    DATA,
    NO_OP
}
```

`DATA` contains an opaque application Command. A Leader appends one internal
`NO_OP` in a new term before serving ReadIndex; it advances commit and apply
without invoking the business StateMachine. Membership entries are outside
this MVP. Physical encoding and persistence belong to `hyperraft-storage`.
