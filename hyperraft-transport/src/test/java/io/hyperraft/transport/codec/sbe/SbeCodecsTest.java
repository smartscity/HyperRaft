package io.hyperraft.transport.codec.sbe;

import static io.hyperraft.transport.codec.sbe.SbeCodecException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.command.Command;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.sbe.example.AccountEncoding;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Balance;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Credit;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Echo;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Receipt;
import io.hyperraft.transport.codec.sbe.example.AccountSbeCodecs;
import io.hyperraft.transport.codec.sbe.example.generated.CreditEncoder;
import io.hyperraft.transport.codec.sbe.example.generated.MessageHeaderEncoder;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SbeCodecsTest {
    @ParameterizedTest
    @EnumSource(AccountEncoding.class)
    void bothEncodingsPreserveRequestsAndTypedResults(AccountEncoding encoding) {
        var sender = encoding.create();
        var receiver = encoding.create();
        var command = new Credit(Long.MIN_VALUE, "账户🙂é");
        var result = new Receipt(Long.MAX_VALUE, "回执");
        assertEquals(command, receiver.commands().decode(sender.commands().encode(command)));
        assertEquals(result, receiver.commands().decodeResult(command,
                sender.commands().encodeResult(command, result)));
        var query = new Balance();
        assertEquals(query, receiver.queries().decodeQuery(sender.queries().encodeQuery(query)));
        assertEquals(result, receiver.queries().decodeResult(query,
                sender.queries().encodeResult(query, result)));
        assertNull(receiver.commands().decodeResult(command, sender.commands().encodeResult(command, null)));
        assertNull(receiver.queries().decodeResult(query, sender.queries().encodeResult(query, null)));
    }

    @ParameterizedTest
    @EnumSource(AccountEncoding.class)
    void encodedAndDecodedArraysHaveIndependentOwnership(AccountEncoding encoding) {
        var codecs = encoding.create();
        byte[] input = {1, 2, 3};
        byte[] first = codecs.queries().encodeQuery(new Echo(input));
        byte[] saved = first.clone();
        input[0] = 99;
        codecs.queries().encodeQuery(new Echo(new byte[10]));
        assertArrayEquals(saved, first);
        Echo decoded = (Echo) codecs.queries().decodeQuery(first);
        Arrays.fill(first, (byte) 0);
        assertArrayEquals(new byte[] {1, 2, 3}, decoded.body());
        var query = new Echo(new byte[0]);
        byte[] response = codecs.queries().encodeResult(query, input);
        byte[] value = codecs.queries().decodeResult(query, response);
        Arrays.fill(response, (byte) 0);
        assertArrayEquals(input, value);
    }

    @Test
    void frameMatchesGeneratedHeaderAndPinnedWireBytes() {
        var codecs = AccountSbeCodecs.create();
        var command = new Credit(7, "a");
        byte[] encoded = codecs.commands().encode(command);
        assertArrayEquals(HexFormat.of().parseHex("080001000410010007000000000000000100000061"), encoded);
        byte[] generated = new byte[encoded.length];
        new CreditEncoder().wrapAndApplyHeader(new UnsafeBuffer(generated), 0, new MessageHeaderEncoder())
                .amount(7).memo("a");
        assertArrayEquals(generated, encoded);
    }

    @Test
    void rejectsEveryTruncationAndTrailingDataWithoutPoisoningNextCall() {
        var codec = AccountSbeCodecs.create().commands();
        var command = new Credit(4, "正常");
        byte[] valid = codec.encode(command);
        for (int length = 0; length < valid.length; length++) {
            byte[] truncated = Arrays.copyOf(valid, length);
            assertThrows(SbeCodecException.class, () -> codec.decode(truncated), "length " + length);
        }
        assertReason(MALFORMED_PAYLOAD, () -> codec.decode(Arrays.copyOf(valid, valid.length + 1)));
        assertReason(MALFORMED_PAYLOAD, () -> codec.decode(null));
        assertEquals(command, codec.decode(valid));
    }

    @Test
    void validatesUnsignedVariableLengthsBeforeAllocating() {
        var codec = AccountSbeCodecs.create().commands();
        byte[] valid = codec.encode(new Credit(1, "a"));
        for (int length : new int[] {-1, Integer.MIN_VALUE, Integer.MAX_VALUE, 32768}) {
            byte[] corrupt = valid.clone();
            new UnsafeBuffer(corrupt).putInt(16, length, ByteOrder.LITTLE_ENDIAN);
            assertReason(MALFORMED_PAYLOAD, () -> codec.decode(corrupt));
        }
    }

    @Test
    void rejectsUnknownSchemasTemplatesVersionsAndBlockLengths() {
        var codecs = AccountSbeCodecs.create();
        byte[] valid = codecs.commands().encode(new Credit(1, ""));
        for (int offset : new int[] {0, 2, 4, 6}) {
            byte[] corrupt = valid.clone();
            new UnsafeBuffer(corrupt).putShort(offset, (short) 60000, ByteOrder.LITTLE_ENDIAN);
            assertReason(offset == 0 || offset == 6 ? SCHEMA_MISMATCH : UNKNOWN_TYPE,
                    () -> codecs.commands().decode(corrupt));
        }
        assertReason(UNKNOWN_TYPE, () -> codecs.commands().decode(codecs.queries().encodeQuery(new Balance())));
        assertReason(UNKNOWN_TYPE, () -> codecs.queries().decodeQuery(valid));
    }

    @Test
    void neverFallsBackToRecordEncoding() {
        var defaults = new DefaultCommandCodec();
        var sbe = AccountSbeCodecs.create().commands();
        var command = new Credit(2, "legacy");
        assertThrows(SbeCodecException.class, () -> sbe.decode(defaults.encode(command)));
        assertThrows(IllegalArgumentException.class, () -> defaults.decode(sbe.encode(command)));
    }

    @Test
    void validatesRequestAndAssociatedResultType() {
        var codecs = AccountSbeCodecs.create();
        assertReason(VALUE_TYPE, () -> codecs.commands().encode(null));
        assertReason(VALUE_TYPE, () -> codecs.queries().encodeQuery(null));
        assertReason(UNKNOWN_TYPE, () -> codecs.commands().encode(new Unregistered()));
        assertReason(VALUE_TYPE, () -> codecs.queries().encodeResult(new Balance(), "wrong type"));
        byte[] wrongResult = codecs.queries().encodeResult(new Echo(new byte[0]), new byte[0]);
        assertReason(SCHEMA_MISMATCH, () -> codecs.queries().decodeResult(new Balance(), wrongResult));
        assertReason(SCHEMA_MISMATCH, () -> codecs.commands().decodeResult(new Credit(1, ""), wrongResult));
    }

    @Test
    void enforcesExactRequestAndResultSizeLimits() {
        var codecs = AccountSbeCodecs.create();
        var command = new Credit(1, "a".repeat(32768 - 20));
        assertEquals(32768, codecs.commands().encode(command).length);
        assertEquals(command, codecs.commands().decode(codecs.commands().encode(command)));
        assertReason(SIZE_LIMIT, () -> codecs.commands().encode(new Credit(1, command.memo() + "a")));
        assertReason(SIZE_LIMIT, () -> codecs.commands().decode(new byte[32769]));
        var query = new Echo(new byte[32768 - 12]);
        assertEquals(32768, codecs.queries().encodeQuery(query).length);
        assertReason(SIZE_LIMIT, () -> codecs.queries().encodeQuery(new Echo(new byte[32768 - 11])));
        byte[] result = new byte[32768 - 13];
        assertEquals(32768, codecs.queries().encodeResult(query, result).length);
        assertArrayEquals(result, codecs.queries().decodeResult(query, codecs.queries().encodeResult(query, result)));
        assertReason(SIZE_LIMIT, () -> codecs.queries().encodeResult(query, new byte[result.length + 1]));
        var receipt = new Receipt(4, "a".repeat(32768 - 21));
        assertEquals(32768, codecs.commands().encodeResult(command, receipt).length);
        assertReason(SIZE_LIMIT, () -> codecs.commands().encodeResult(command,
                new Receipt(4, receipt.memo() + "a")));
    }

    @Test
    void rejectsInvalidNullRepresentationAndAcceptsEmptyBinaryValues() {
        var codecs = AccountSbeCodecs.create();
        var query = new Balance();
        byte[] nullResult = codecs.queries().encodeResult(query, null);
        nullResult[8] = 2;
        assertReason(MALFORMED_PAYLOAD, () -> codecs.queries().decodeResult(query, nullResult));
        var echo = new Echo(new byte[0]);
        assertNull(codecs.queries().decodeResult(echo, codecs.queries().encodeResult(echo, null)));
        assertArrayEquals(new byte[0], codecs.queries().decodeResult(echo,
                codecs.queries().encodeResult(echo, new byte[0])));
    }

    @Test
    void registrationRejectsDuplicateTypesAndWireIdentities() {
        var request = AccountSbeCodecs.credit();
        var result = AccountSbeCodecs.receipt();
        assertThrows(IllegalArgumentException.class, () -> SbeCodecs.builder()
                .command(request, result).command(request, result).build());
        var duplicate = new Forwarding<>(AccountSbeCodecs.balance()) {
            @Override
            public SbeMessageType messageType() {
                return request.messageType();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> SbeCodecs.builder()
                .command(request, result).query(duplicate, result).build());
        assertThrows(IllegalArgumentException.class, () -> SbeCodecs.builder()
                .command(request, result).query(AccountSbeCodecs.balance(), AccountSbeCodecs.receipt()).build());
        assertDoesNotThrow(() -> SbeCodecs.builder().command(request, result)
                .query(AccountSbeCodecs.balance(), result).build());
    }

    @Test
    void boundsRegistrationAndSnapshotsBuilderState() {
        var request = AccountSbeCodecs.credit();
        var result = AccountSbeCodecs.receipt();
        var builder = SbeCodecs.builder().command(request, result);
        var built = builder.build();
        builder.query(AccountSbeCodecs.balance(), result);
        assertReason(UNKNOWN_TYPE, () -> built.queries().encodeQuery(new Balance()));
        assertDoesNotThrow(() -> builder.build().queries().encodeQuery(new Balance()));
        var full = SbeCodecs.builder();
        for (int i = 0; i < SbeCodecs.MAX_REQUEST_BINDINGS; i++) {
            full.command(request, result);
        }
        assertThrows(IllegalArgumentException.class, () -> full.command(request, result));
    }

    @Test
    void rejectsAdapterLengthFailureBeforeEncodingAndEnforcesConsumption() {
        var calls = new AtomicInteger();
        var huge = new Forwarding<>(AccountSbeCodecs.credit()) {
            @Override
            public int encodedLength(Credit value) {
                return Integer.MAX_VALUE;
            }

            @Override
            public void encode(Credit value, MutableDirectBuffer target) {
                calls.incrementAndGet();
            }
        };
        var codec = SbeCodecs.builder().command(huge, AccountSbeCodecs.receipt()).build().commands();
        assertReason(SIZE_LIMIT, () -> codec.encode(new Credit(1, "")));
        assertEquals(0, calls.get());
        var incomplete = new Forwarding<>(AccountSbeCodecs.credit()) {
            @Override
            public SbeDecoded<Credit> decode(DirectBuffer source) {
                return new SbeDecoded<>(new Credit(0, ""), 0);
            }
        };
        var decoder = SbeCodecs.builder().command(incomplete, AccountSbeCodecs.receipt()).build().commands();
        byte[] bytes = AccountSbeCodecs.create().commands().encode(new Credit(1, ""));
        assertReason(MALFORMED_PAYLOAD, () -> decoder.decode(bytes));
    }

    @Test
    void schemaMetadataRejectsReservedAndNegativeValues() {
        assertThrows(IllegalArgumentException.class, () -> new SbeMessageType(-1, 1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new SbeMessageType(1, 65535, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new SbeMessageType(1, 1, 65535, 0));
        assertThrows(IllegalArgumentException.class, () -> new SbeMessageType(1, 1, 1, -1));
    }

    @Test
    void sharedBindingsRemainIndependentAcrossConcurrentCalls() throws Exception {
        var codecs = AccountSbeCodecs.create();
        try (var workers = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("sbe-concurrency", 4, 4, ShutdownPolicy.DRAIN))) {
            CompletableFuture<?>[] tasks = IntStream.range(0, 4).mapToObj(worker ->
                    CompletableFuture.runAsync(() -> {
                        for (int i = 0; i < 100; i++) {
                            var command = new Credit(worker * 100L + i, "业务-" + worker + "-" + i);
                            var result = new Receipt(command.amount(), command.memo());
                            assertEquals(command, codecs.commands().decode(codecs.commands().encode(command)));
                            assertEquals(result, codecs.commands().decodeResult(command,
                                    codecs.commands().encodeResult(command, result)));
                            assertEquals(result, codecs.queries().decodeResult(new Balance(),
                                    codecs.queries().encodeResult(new Balance(), result)));
                        }
                    }, workers.executor())).toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(tasks).get(10, TimeUnit.SECONDS);
        }
    }

    private static void assertReason(SbeCodecException.Reason reason, Runnable call) {
        assertEquals(reason, assertThrows(SbeCodecException.class, call::run).reason());
    }

    private record Unregistered() implements Command<Receipt> {}

    private static class Forwarding<T> implements SbeMessageCodec<T> {
        private final SbeMessageCodec<T> delegate;

        Forwarding(SbeMessageCodec<T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public Class<T> javaType() {
            return delegate.javaType();
        }

        @Override
        public SbeMessageType messageType() {
            return delegate.messageType();
        }

        @Override
        public int encodedLength(T value) {
            return delegate.encodedLength(value);
        }

        @Override
        public void encode(T value, MutableDirectBuffer target) {
            delegate.encode(value, target);
        }

        @Override
        public SbeDecoded<T> decode(DirectBuffer source) {
            return delegate.decode(source);
        }
    }
}
