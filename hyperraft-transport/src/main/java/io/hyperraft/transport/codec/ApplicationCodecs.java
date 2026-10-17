package io.hyperraft.transport.codec;

import io.hyperraft.transport.codec.sbe.SbeCodecs;
import java.util.Objects;

/**
 * Owns startup selection of the command and query strategies as one codec pair.
 *
 * <p>Assembly opens no runtime resources. The immutable pair may be shared when
 * its adapters honor their concurrent invocation contracts.
 */
public record ApplicationCodecs(CommandCodec commands, QueryCodec queries) {
    public ApplicationCodecs {
        Objects.requireNonNull(commands, "commands");
        Objects.requireNonNull(queries, "queries");
    }

    /**
     * Loads the selected built-in encoding, discovering business mappings only for SBE.
     */
    public static ApplicationCodecs load(CodecFormat format) {
        return resolve(format, null, null);
    }

    /**
     * Preserves legacy explicit overrides with RECORD and rejects them with SBE.
     *
     * <p>Null overrides mean use the configured strategy. Conflicts fail before
     * callers open storage, channels or workers; configuration never silently loses.
     */
    public static ApplicationCodecs resolve(
            CodecFormat format, CommandCodec commands, QueryCodec queries) {
        Objects.requireNonNull(format, "codec");
        return switch (format) {
            case RECORD -> new ApplicationCodecs(
                    commands == null ? new DefaultCommandCodec() : commands,
                    queries == null ? new DefaultQueryCodec() : queries);
            case SBE -> {
                if (commands != null || queries != null) {
                    throw new IllegalArgumentException(
                            "codec=SBE cannot be combined with explicit CommandCodec/QueryCodec overrides");
                }
                var sbe = SbeCodecs.load();
                yield new ApplicationCodecs(sbe.commands(), sbe.queries());
            }
        };
    }
}
