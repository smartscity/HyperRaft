package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountModel;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.Status;
import io.hyperraft.benchmark.account.AccountSbeCodecs;
import io.hyperraft.transport.codec.TargetCommandCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class AccountSbeCodecTest {
    private static final Request REQUEST = new Request(1, 0, 1, 5);
    private static final Result RESULT = new Result(1, Status.SUCCESS, 95, 105, 1);

    @Test
    void generatedRequestAndResultMatchIndependentGoldenFixtures() {
        var codec = AccountSbeCodecs.create();
        byte[] request = HexFormat.of().parseHex(
                "1800010069100100010000000000000000000000010000000500000000000000");
        byte[] result = HexFormat.of().parseHex(
                "21000200691001000100000000000000005f0000000000000069000000000000000100000000000000");
        assertEquals(32, request.length);
        assertEquals(41, result.length);
        assertArrayEquals(request, codec.encode(REQUEST));
        assertArrayEquals(result, codec.encodeResult(REQUEST, RESULT));
        assertEquals(REQUEST, codec.decode(request));
        assertEquals(RESULT, codec.decodeResult(REQUEST, result));
        for (Status status : Status.values()) {
            var value = new Result(1, status, 95, -1, 1);
            assertEquals(value, codec.decodeResult(REQUEST, codec.encodeResult(REQUEST, value)));
        }
    }

    @Test
    void callerTargetWritesSameBytesAndPreservesBoundsPositionAndOrder() {
        var codec = assertInstanceOf(TargetCommandCodec.class, AccountSbeCodecs.create());
        for (ByteBuffer target : new ByteBuffer[] {ByteBuffer.allocate(100), ByteBuffer.allocateDirect(100)}) {
            target.order(ByteOrder.BIG_ENDIAN).position(7);
            codec.encodeTo(REQUEST, target);
            assertEquals(39, target.position());
            assertEquals(ByteOrder.BIG_ENDIAN, target.order());
            byte[] actual = new byte[32];
            target.position(7).get(actual);
            assertArrayEquals(codec.encode(REQUEST), actual);
            target.position(9);
            codec.encodeResultTo(REQUEST, RESULT, target);
            assertEquals(50, target.position());
            byte[] actualResult = new byte[41];
            target.position(9).get(actualResult);
            assertArrayEquals(codec.encodeResult(REQUEST, RESULT), actualResult);
        }
        ByteBuffer shortTarget = ByteBuffer.allocate(31);
        assertThrows(IllegalArgumentException.class, () -> codec.encodeTo(REQUEST, shortTarget));
        assertEquals(0, shortTarget.position());
        assertArrayEquals(new byte[31], shortTarget.array());
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeTo(REQUEST, ByteBuffer.allocate(32).asReadOnlyBuffer()));
        assertEquals(32, codec.encodedLength(REQUEST));
        assertEquals(41, codec.resultEncodedLength(REQUEST, RESULT));
    }

    @Test
    void rejectsWrongIdentityVersionLengthValuesAndLegacyPayloads() {
        var codec = AccountSbeCodecs.create();
        byte[] original = codec.encode(REQUEST);
        for (int offset : new int[] {0, 2, 4, 6}) {
            byte[] invalid = original.clone();
            invalid[offset]++;
            assertThrows(IllegalArgumentException.class, () -> codec.decode(invalid));
        }
        for (int length : new int[] {0, 7, 31, 33}) {
            assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(original, length)));
        }
        byte[] invalidRequest = original.clone();
        Arrays.fill(invalidRequest, 8, 16, (byte) 0);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(invalidRequest));
        byte[] invalidResult = codec.encodeResult(REQUEST, RESULT);
        invalidResult[16] = (byte) 255;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeResult(REQUEST, invalidResult));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new AccountCodec().encode(REQUEST)));
        assertThrows(IllegalArgumentException.class,
                () -> new AccountCodec().decode(codec.encode(REQUEST)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encode(new AccountModel.Commands(List.of(REQUEST))));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeResult(REQUEST, null));
    }

    @Test
    void sharedBindingsRemainIndependentAcrossConcurrentCalls() throws Exception {
        var codec = AccountSbeCodecs.create();
        try (var executor = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<java.util.concurrent.Future<?>>();
            for (int worker = 0; worker < 4; worker++) {
                final int owner = worker;
                tasks.add(executor.submit(() -> {
                    for (int i = 1; i <= 100; i++) {
                        var request = new Request(owner * 100L + i, 0, 1, i);
                        assertEquals(request, codec.decode(codec.encode(request)));
                        var result = new Result(request.id(), Status.SUCCESS, 1000 - i, i, i);
                        assertEquals(result, codec.decodeResult(request, codec.encodeResult(request, result)));
                    }
                }));
            }
            for (var task : tasks) {
                task.get();
            }
        }
    }

    @Test
    void explicitSelectionPreservesDefaultAndReportsSchemaIdentity() {
        String previous = System.getProperty(AccountBenchmarkCodecs.PROPERTY);
        try {
            System.clearProperty(AccountBenchmarkCodecs.PROPERTY);
            assertInstanceOf(AccountCodec.class, AccountBenchmarkCodecs.createNormal());
            assertEquals("LEGACY", AccountBenchmarkCodecs.metadata().get("codec"));
            assertEquals(1024, AccountBenchmarkCodecs.metadata(1024).get("requestBytes"));
            System.setProperty(AccountBenchmarkCodecs.PROPERTY, "SBE");
            assertEquals(REQUEST, AccountBenchmarkCodecs.createNormal().decode(
                    AccountBenchmarkCodecs.forPayload(32).encode(REQUEST)));
            var metadata = AccountBenchmarkCodecs.metadata();
            assertEquals(4201, metadata.get("schemaId"));
            assertEquals(64, metadata.get("schemaSha256").toString().length());
            assertThrows(IllegalArgumentException.class, () -> AccountBenchmarkCodecs.forPayload(29));
            assertThrows(IllegalArgumentException.class, () -> AccountBenchmarkCodecs.metadata(29));
            assertThrows(IllegalArgumentException.class,
                    () -> AccountBenchmarkCodecs.forMode(AccountComparisonTarget.Mode.PRECOMPUTED));
            System.setProperty(AccountBenchmarkCodecs.PROPERTY, "unknown");
            assertThrows(IllegalArgumentException.class, AccountBenchmarkCodecs::createNormal);
        } finally {
            if (previous == null) {
                System.clearProperty(AccountBenchmarkCodecs.PROPERTY);
            } else {
                System.setProperty(AccountBenchmarkCodecs.PROPERTY, previous);
            }
        }
    }
}
