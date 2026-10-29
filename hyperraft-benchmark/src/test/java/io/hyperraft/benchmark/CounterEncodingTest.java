package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.benchmark.codec.CounterEncoding;
import io.hyperraft.transport.codec.sbe.SbeCodecException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks codec ownership, rejection and real replicated write results without a
 * timed throughput workload.
 */
class CounterEncodingTest {
    @TempDir
    Path root;

    @Test
    void bothEncodingsPreserveTheSameBusinessFieldsAndResults() {
        for (CounterEncoding encoding : CounterEncoding.values()) {
            var codec = encoding.create();
            for (int size : new int[] {12, 32, 16384}) {
                var command = new CounterCodec().command(size);
                byte[] bytes = codec.encode(command);
                var decoded = (BenchmarkCluster.IncrementCommand) codec.decode(bytes);
                assertEquals(command.delta(), decoded.delta());
                assertArrayEquals(command.padding(), decoded.padding());
                java.util.Arrays.fill(bytes, (byte) 0);
                assertArrayEquals(command.padding(), decoded.padding());
                for (long result : new long[] {0, 1, Long.MAX_VALUE, Long.MIN_VALUE}) {
                    assertEquals(result, codec.decodeResult(command, codec.encodeResult(command, result)));
                }
            }
        }
    }

    @Test
    void sbeRejectsMalformedLengthWrongSchemaAndTruncationWithoutPoisoningCodec() {
        var codec = CounterEncoding.SBE.create();
        var command = new CounterCodec().command(32);
        byte[] bytes = codec.encode(command);
        byte[] invalidLength = bytes.clone();
        ByteBuffer.wrap(invalidLength).order(ByteOrder.LITTLE_ENDIAN).putInt(16, Integer.MAX_VALUE);
        assertThrows(SbeCodecException.class, () -> codec.decode(invalidLength));
        byte[] wrongSchema = bytes.clone();
        wrongSchema[4] ^= 1;
        assertThrows(SbeCodecException.class, () -> codec.decode(wrongSchema));
        for (int length : new int[] {0, 7, 8, 15, 19, bytes.length - 1}) {
            assertThrows(SbeCodecException.class,
                    () -> codec.decode(java.util.Arrays.copyOf(bytes, length)));
        }
        assertArrayEquals(command.padding(),
                ((BenchmarkCluster.IncrementCommand) codec.decode(bytes)).padding());
    }

    @Test
    @Timeout(90)
    void nativeAeronWritesReturnAppliedValuesAndAllReplicasAgree() throws Exception {
        for (CounterEncoding encoding : CounterEncoding.values()) {
            try (var cluster = new BenchmarkCluster(root.resolve(encoding.name()), 3, 1, 2,
                    encoding.create())) {
                cluster.awaitLeaders(Duration.ofSeconds(30));
                var group = cluster.groups().getFirst();
                try (var client = cluster.writeClient(8)) {
                    for (long expected = 1; expected <= 8; expected++) {
                        assertEquals(expected, client.execute(group, new CounterCodec().command(32))
                                .toCompletableFuture().get(15, TimeUnit.SECONDS));
                    }
                }
                cluster.verify(Map.of(group, 8L), Duration.ofSeconds(20));
            }
        }
    }
}
