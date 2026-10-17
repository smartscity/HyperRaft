package io.hyperraft.transport.codec.sbe.example;

import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;

/**
 * Selects two encodings of exactly the same example business model.
 */
public enum AccountEncoding {
    RECORD {
        @Override
        public Codecs create() {
            return new Codecs(new DefaultCommandCodec(), new DefaultQueryCodec());
        }
    },
    SBE {
        @Override
        public Codecs create() {
            var codecs = AccountSbeCodecs.create();
            return new Codecs(codecs.commands(), codecs.queries());
        }
    };

    /**
     * Creates a separately assembled pair, as independently deployed peers would do.
     */
    public abstract Codecs create();

    /**
     * Carries the existing injection contracts without introducing a production facade.
     */
    public record Codecs(CommandCodec commands, QueryCodec queries) {}
}
