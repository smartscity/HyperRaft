package io.hyperraft.client;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import org.junit.jupiter.api.Test;

/**
 * Verifies codec failures precede Client resource assembly, even without network settings.
 */
class CodecConfigurationTest {
    @Test
    void missingSbeSchemaFailsBeforeClientResourcesOpen() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> HyperRaftClient.builder().codec(CodecFormat.SBE).build());
        assertTrue(failure.getMessage().contains("SbeSchemaProvider"));
    }

    @Test
    void explicitOverrideCannotSilentlyDefeatSbeSelection() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> HyperRaftClient.builder().codec(CodecFormat.SBE)
                        .commandCodec(new DefaultCommandCodec()).build());
        assertTrue(failure.getMessage().contains("overrides"));
    }
}
