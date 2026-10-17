package io.hyperraft.transport.codec;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.transport.codec.sbe.SbeCodecs;
import io.hyperraft.transport.codec.sbe.SbeSchemaProvider;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Balance;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Credit;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Receipt;
import io.hyperraft.transport.codec.sbe.example.AccountSbeSchemaProvider;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies configuration selection and isolated ServiceLoader failure boundaries.
 */
class ApplicationCodecsTest {
    private static final String SERVICE = "META-INF/services/" + SbeSchemaProvider.class.getName();

    @Test
    void recordDoesNotInspectBrokenSbeProviders(@TempDir Path root) throws Exception {
        withProviders(root, "missing.Provider", () -> {
            var codecs = ApplicationCodecs.load(CodecFormat.RECORD);
            assertInstanceOf(DefaultCommandCodec.class, codecs.commands());
            assertInstanceOf(DefaultQueryCodec.class, codecs.queries());
        });
    }

    @Test
    void sbeLoadsIndependentCompatiblePairs(@TempDir Path root) throws Exception {
        withProviders(root, AccountSbeSchemaProvider.class.getName(), () -> {
            var writer = ApplicationCodecs.load(CodecFormat.SBE);
            var reader = ApplicationCodecs.load(CodecFormat.SBE);
            var command = new Credit(9, "配置🙂");
            var result = new Receipt(9, "配置🙂");
            assertEquals(command, reader.commands().decode(writer.commands().encode(command)));
            assertEquals(result, reader.commands().decodeResult(command,
                    writer.commands().encodeResult(command, result)));
            var query = new Balance();
            assertEquals(query, reader.queries().decodeQuery(writer.queries().encodeQuery(query)));
            assertEquals(result, reader.queries().decodeResult(query,
                    writer.queries().encodeResult(query, result)));
        });
    }

    @Test
    void missingOrEmptyProvidersFail(@TempDir Path root) throws Exception {
        withProviders(root, null, () -> assertThrows(IllegalArgumentException.class,
                () -> ApplicationCodecs.load(CodecFormat.SBE)));
        withProviders(root, EmptyProvider.class.getName(), () -> assertThrows(IllegalArgumentException.class,
                () -> ApplicationCodecs.load(CodecFormat.SBE)));
    }

    @Test
    void malformedProvidersAndProviderFailuresDoNotFallback(@TempDir Path root) throws Exception {
        withProviders(root, "missing.Provider", () -> {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> ApplicationCodecs.load(CodecFormat.SBE));
            assertInstanceOf(java.util.ServiceConfigurationError.class, error.getCause());
        });
        withProviders(root, ThrowingProvider.class.getName(), () -> assertThrows(IllegalStateException.class,
                () -> ApplicationCodecs.load(CodecFormat.SBE)));
    }

    @Test
    void overlappingProvidersFailRegardlessOfDiscoveryOrder(@TempDir Path root) throws Exception {
        String first = AccountSbeSchemaProvider.class.getName();
        String second = DuplicateProvider.class.getName();
        for (String descriptors : new String[]{first + "\n" + second, second + "\n" + first}) {
            withProviders(root, descriptors, () -> assertThrows(IllegalArgumentException.class,
                    () -> ApplicationCodecs.load(CodecFormat.SBE)));
        }
    }

    @Test
    void explicitLegacyOverridesArePreservedAndSbeConflictsFail() {
        var commands = new DefaultCommandCodec();
        var queries = new DefaultQueryCodec();
        var codecs = ApplicationCodecs.resolve(CodecFormat.RECORD, commands, queries);
        assertSame(commands, codecs.commands());
        assertSame(queries, codecs.queries());
        assertInstanceOf(DefaultQueryCodec.class,
                ApplicationCodecs.resolve(CodecFormat.RECORD, commands, null).queries());
        assertThrows(IllegalArgumentException.class,
                () -> ApplicationCodecs.resolve(CodecFormat.SBE, commands, null));
        assertThrows(IllegalArgumentException.class,
                () -> ApplicationCodecs.resolve(CodecFormat.SBE, null, queries));
        assertThrows(NullPointerException.class, () -> ApplicationCodecs.load(null));
    }

    private void withProviders(Path root, String descriptor, Runnable assertion) throws Exception {
        URL resource = descriptor == null ? null
                : Files.writeString(root.resolve("providers"), descriptor).toUri().toURL();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        ClassLoader isolated = new ClassLoader(previous) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                if (SERVICE.equals(name)) {
                    return resource == null ? Collections.emptyEnumeration()
                            : Collections.enumeration(java.util.List.of(resource));
                }
                return super.getResources(name);
            }
        };
        try {
            thread.setContextClassLoader(isolated);
            assertion.run();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class EmptyProvider implements SbeSchemaProvider {
        @Override
        public void register(SbeCodecs.Builder builder) {
        }
    }

    public static final class ThrowingProvider implements SbeSchemaProvider {
        @Override
        public void register(SbeCodecs.Builder builder) {
            throw new IllegalStateException("application mapping failed");
        }
    }

    public static final class DuplicateProvider implements SbeSchemaProvider {
        @Override
        public void register(SbeCodecs.Builder builder) {
            new AccountSbeSchemaProvider().register(builder);
        }
    }
}
