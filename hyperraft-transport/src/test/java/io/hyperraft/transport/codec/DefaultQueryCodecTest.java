package io.hyperraft.transport.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.query.Query;
import org.junit.jupiter.api.Test;

final class DefaultQueryCodecTest {
    private final DefaultQueryCodec codec = new DefaultQueryCodec();

    @Test
    void roundTripsRecordQueryAndSupportedResultShapes() {
        Query<?> decoded = codec.decodeQuery(codec.encodeQuery(
                new Lookup(42, new Detail("owner", new byte[] { 1, 2 }), Flag.ON)));
        Lookup lookup = (Lookup) decoded;
        assertEquals(42, lookup.id());
        assertEquals("owner", lookup.detail().name());
        assertArrayEquals(new byte[] { 1, 2 }, lookup.detail().data());
        assertEquals(Flag.ON, lookup.flag());

        assertEquals(7L, codec.decodeResult(new Counter(),
                codec.encodeResult(new Counter(), 7L)));
        assertEquals("value", codec.decodeResult(new Text(),
                codec.encodeResult(new Text(), "value")));
        assertArrayEquals(new byte[] { 3, 4 }, codec.decodeResult(new Bytes(),
                codec.encodeResult(new Bytes(), new byte[] { 3, 4 })));
        assertEquals(Flag.OFF, codec.decodeResult(new EnumValue(),
                codec.encodeResult(new EnumValue(), Flag.OFF)));
        assertEquals(new Detail("x", null), codec.decodeResult(new RecordValue(),
                codec.encodeResult(new RecordValue(), new Detail("x", null))));
        assertNull(codec.decodeResult(new Text(), codec.encodeResult(new Text(), null)));
    }

    @Test
    void rejectsUnsupportedShapeTypeMismatchAndOversizedResult() {
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeQuery(new Unsupported()));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decodeResult(new Counter(),
                        codec.encodeResult(new Text(), "not a Long")));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeResult(new Bytes(), new byte[33 * 1024]));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeResult(new Counter(), new Object()));
    }

    private enum Flag { ON, OFF }
    private record Detail(String name, byte[] data) { }
    private record Lookup(long id, Detail detail, Flag flag) implements Query<String> { }
    private record Counter() implements Query<Long> { }
    private record Text() implements Query<String> { }
    private record Bytes() implements Query<byte[]> { }
    private record EnumValue() implements Query<Flag> { }
    private record RecordValue() implements Query<Detail> { }
    private static final class Unsupported implements Query<Long> { }
}
