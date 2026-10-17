# Checksum, time, and number helpers — future-only sketch

There are no `io.hyperraft.tools.checksum`, `.time`, or `.number` packages in
the current implementation. Existing codecs own their concrete checksums, and callers
use JDK time and number types at their owning boundaries. This page does not
define a current `Checksum`, `TimeValues`, or `DecimalValues` API.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

</details>
