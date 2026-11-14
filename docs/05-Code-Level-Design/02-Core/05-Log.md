# Log

## Immutable payload access (2026-11-14)

The current `LogEntry` owns a defensive copy of its opaque payload; the public
`payload()` accessor also returns a copy. `payloadLength()` returns the size
without allocation. `copyPayloadTo(java.nio.ByteBuffer)` copies directly into
caller-owned heap or direct storage without exposing the owned array. It checks
remaining capacity before mutation, advances by exactly the payload length and
preserves byte order. It retains no target and imports no transport/native-buffer
type. These additive operations change no entry identity, format or durability.

The earlier structural sketch below is retained; current membership entry
semantics are owned by the membership and storage designs.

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
