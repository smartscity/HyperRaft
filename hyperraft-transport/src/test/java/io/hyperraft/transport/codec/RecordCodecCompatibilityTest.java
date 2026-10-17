package io.hyperraft.transport.codec;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

class RecordCodecCompatibilityTest {
    enum Choice {
        FIRST,
        SECOND
    }

    record Values(
            boolean flag,
            byte tiny,
            short small,
            int number,
            long large,
            float single,
            double twice,
            String text,
            byte[] data,
            Choice choice)
            implements Command<Long> {}

    record Read(long key) implements Query<Result> {}

    record Result(String text, Long number, Choice choice) {}

    record Nested(Nested child) implements Query<Nested> {}

    @Test
    void commandEncodingMatchesVersionOneGoldenFields() {
        var codec = new DefaultCommandCodec();
        Values value =
                new Values(
                        true,
                        (byte) 2,
                        (short) 3,
                        4,
                        5,
                        1.0f,
                        2.0,
                        "hi",
                        new byte[] {7, 8},
                        Choice.SECOND);
        byte[] golden =
                envelope(
                        Values.class,
                        "010200030000000400000000000000053f8000004000000000000000"
                                + "000000026869000000020708000000065345434f4e44");
        assertArrayEquals(golden, codec.encode(value));
        Values decoded = (Values) codec.decode(golden);
        assertEquals(value.text(), decoded.text());
        assertEquals(value.choice(), decoded.choice());
        assertArrayEquals(value.data(), decoded.data());
    }

    @Test
    void commandNullFieldsKeepMinusOneLengths() {
        var codec = new DefaultCommandCodec();
        Values value = new Values(false, (byte) 0, (short) 0, 0, 0, 0, 0, null, null, null);
        byte[] encoded = codec.encode(value);
        assertEquals(
                "ffffffffffffffffffffffff",
                HexFormat.of().formatHex(encoded, encoded.length - 12, encoded.length));
        Values decoded = (Values) codec.decode(encoded);
        assertNull(decoded.text());
        assertNull(decoded.data());
        assertNull(decoded.choice());
    }

    @Test
    void queryResultKeepsPresenceMarkersAndNestedRecordLayout() {
        var codec = new DefaultQueryCodec();
        Read query = new Read(7);
        assertArrayEquals(envelope(Read.class, "0000000000000007"), codec.encodeQuery(query));
        Result result = new Result("x", null, Choice.FIRST);
        byte[] golden = envelope(Result.class, "010100000001780001000000054649525354");
        assertArrayEquals(golden, codec.encodeResult(query, result));
        assertEquals(result, codec.decodeResult(query, golden));
    }

    @Test
    void recursionAndTrailingBytesStayRejected() {
        var codec = new DefaultQueryCodec();
        Nested nested = new Nested(null);
        for (int index = 0; index < 10; index++) {
            nested = new Nested(nested);
        }
        Nested tooDeep = nested;
        assertThrows(IllegalArgumentException.class, () -> codec.encodeQuery(tooDeep));
        byte[] encoded = codec.encodeQuery(new Read(1));
        byte[] trailing = java.util.Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeQuery(trailing));
    }

    private byte[] envelope(Class<?> type, String fields) {
        byte[] name = type.getName().getBytes(StandardCharsets.UTF_8);
        byte[] values = HexFormat.of().parseHex(fields);
        return ByteBuffer.allocate(5 + name.length + values.length)
                .put((byte) 1)
                .putInt(name.length)
                .put(name)
                .put(values)
                .array();
    }
}
