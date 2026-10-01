# Binary

```java
public final class BinaryReader {
    public int readInt(byte[] source, int offset);
    public long readLong(byte[] source, int offset);
    public short readShort(byte[] source, int offset);
}

public final class BinaryWriter {
    public void writeInt(byte[] target, int offset, int value);
    public void writeLong(byte[] target, int offset, long value);
    public void writeShort(byte[] target, int offset, short value);
}

public enum ByteOrder {
    BIG_ENDIAN,
    LITTLE_ENDIAN
}
```
