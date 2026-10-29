package io.hyperraft.benchmark.codec;

import io.hyperraft.benchmark.BenchmarkCluster.IncrementCommand;
import io.hyperraft.benchmark.CounterCodec;
import io.hyperraft.transport.codec.CommandCodec;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measures request and typed-result codec round trips without network or Raft.
 *
 * <p>Each JMH thread owns its inputs. Returned decoded objects are consumed by
 * JMH. Results are nanoseconds per round trip, never inferred Aeron latency.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
public class CodecRoundTripBenchmark {
    @Param({"RECORD", "SBE"})
    public String encoding;
    private CommandCodec codec;
    private IncrementCommand command;

    /**
     * Resolves the same strategies and business input used by the Aeron cases.
     */
    @Setup
    public void setup() {
        codec = CounterEncoding.valueOf(encoding).create();
        command = new CounterCodec().command(32);
    }

    /**
     * Includes request encoding, bounded framing and independent decoded storage.
     */
    @Benchmark
    public Object requestRoundTrip() {
        return codec.decode(codec.encode(command));
    }

    /**
     * Includes the public typed-result strategy in both directions.
     */
    @Benchmark
    public Long resultRoundTrip() {
        return codec.decodeResult(command, codec.encodeResult(command, 42L));
    }
}
