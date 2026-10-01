# Log Storage

```java
public interface LogStorage {
    void append(LogEntry entry);
    void append(List<LogEntry> entries);

    Optional<LogEntry> get(long index);
    List<LogEntry> get(long fromInclusive, long toInclusive);

    long firstIndex();
    long lastIndex();

    void truncatePrefix(long firstIndexKept);
    void truncateSuffix(long lastIndexKept);

    void sync();
}
```
