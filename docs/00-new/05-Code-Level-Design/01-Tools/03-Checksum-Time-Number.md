# Checksum / Time / Number

```java
public interface Checksum {
    int calculate(byte[] source, int offset, int length);
}

public final class Crc32Checksum implements Checksum {}

public final class TimeValues {
    public static long millisToNanos(long millis);
    public static long nanosToMillis(long nanos);
}

public final class DecimalValues {
    public static BigDecimal scale(BigDecimal value, int scale, RoundingMode roundingMode);
}
```
