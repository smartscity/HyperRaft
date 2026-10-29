package io.hyperraft.benchmark.codec;

import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;

/**
 * Comparison-only factory for two existing business encoding strategies.
 */
public enum CounterEncoding {
    RECORD {
        @Override
        public CommandCodec create() {
            return new DefaultCommandCodec();
        }
    },
    SBE {
        @Override
        public CommandCodec create() {
            return CounterSbeCodecs.create();
        }
    };

    /**
     * Returns an independent immutable/thread-safe codec for an iteration.
     */
    public abstract CommandCodec create();
}
