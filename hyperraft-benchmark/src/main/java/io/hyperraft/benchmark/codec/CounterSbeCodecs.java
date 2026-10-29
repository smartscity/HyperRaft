package io.hyperraft.benchmark.codec;

import io.hyperraft.benchmark.BenchmarkCluster.IncrementCommand;
import io.hyperraft.benchmark.codec.generated.CounterResultDecoder;
import io.hyperraft.benchmark.codec.generated.CounterResultEncoder;
import io.hyperraft.benchmark.codec.generated.IncrementDecoder;
import io.hyperraft.benchmark.codec.generated.IncrementEncoder;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.sbe.SbeCodecs;
import io.hyperraft.transport.codec.sbe.SbeDecoded;
import io.hyperraft.transport.codec.sbe.SbeMessageCodec;
import io.hyperraft.transport.codec.sbe.SbeMessageType;
import java.nio.ByteOrder;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

/**
 * Benchmark-owned generated SBE mappings for the existing Counter command/result.
 *
 * <p>Bindings are immutable and each call owns its generated flyweight. Decoding
 * validates variable lengths before allocation and returns independent storage.
 * Null results are rejected because the Counter always returns a non-null long.
 */
public final class CounterSbeCodecs {
    private CounterSbeCodecs() {
    }

    /**
     * Builds one thread-safe strategy without registering global application types.
     */
    public static CommandCodec create() {
        return SbeCodecs.builder().command(new IncrementMapping(), new ResultMapping())
                .build().commands();
    }

    private static final class IncrementMapping implements SbeMessageCodec<IncrementCommand> {
        @Override
        public Class<IncrementCommand> javaType() {
            return IncrementCommand.class;
        }

        @Override
        public SbeMessageType messageType() {
            return new SbeMessageType(IncrementEncoder.SCHEMA_ID, IncrementEncoder.TEMPLATE_ID,
                    IncrementEncoder.SCHEMA_VERSION, IncrementEncoder.BLOCK_LENGTH);
        }

        @Override
        public int encodedLength(IncrementCommand value) {
            if (value.padding() == null || value.padding().length > 16384) {
                throw new IllegalArgumentException("Counter padding exceeds schema bound");
            }
            return Math.addExact(IncrementEncoder.BLOCK_LENGTH + 4, value.padding().length);
        }

        @Override
        public void encode(IncrementCommand value, MutableDirectBuffer target) {
            new IncrementEncoder().wrap(target, 0).delta(value.delta())
                    .putPadding(value.padding(), 0, value.padding().length);
        }

        @Override
        public SbeDecoded<IncrementCommand> decode(DirectBuffer source) {
            int fixed = IncrementDecoder.BLOCK_LENGTH;
            if (source.capacity() < fixed + 4) {
                throw new IllegalArgumentException("truncated Counter padding length");
            }
            int length = source.getInt(fixed, ByteOrder.LITTLE_ENDIAN);
            if (length < 0 || length > 16384 || length != source.capacity() - fixed - 4) {
                throw new IllegalArgumentException("invalid Counter padding length");
            }
            var decoder = new IncrementDecoder().wrap(source, 0, fixed,
                    IncrementDecoder.SCHEMA_VERSION);
            long delta = decoder.delta();
            byte[] padding = new byte[length];
            decoder.getPadding(padding, 0, length);
            return new SbeDecoded<>(new IncrementCommand(delta, padding), decoder.encodedLength());
        }
    }

    private static final class ResultMapping implements SbeMessageCodec<Long> {
        @Override
        public Class<Long> javaType() {
            return Long.class;
        }

        @Override
        public SbeMessageType messageType() {
            return new SbeMessageType(CounterResultEncoder.SCHEMA_ID,
                    CounterResultEncoder.TEMPLATE_ID, CounterResultEncoder.SCHEMA_VERSION,
                    CounterResultEncoder.BLOCK_LENGTH);
        }

        @Override
        public int encodedLength(Long value) {
            java.util.Objects.requireNonNull(value, "Counter result");
            return CounterResultEncoder.BLOCK_LENGTH;
        }

        @Override
        public void encode(Long value, MutableDirectBuffer target) {
            new CounterResultEncoder().wrap(target, 0).value(value);
        }

        @Override
        public SbeDecoded<Long> decode(DirectBuffer source) {
            var decoder = new CounterResultDecoder().wrap(source, 0,
                    CounterResultDecoder.BLOCK_LENGTH, CounterResultDecoder.SCHEMA_VERSION);
            return new SbeDecoded<>(decoder.value(), decoder.encodedLength());
        }
    }
}
