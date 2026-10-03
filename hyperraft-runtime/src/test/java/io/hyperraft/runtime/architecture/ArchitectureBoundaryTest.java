package io.hyperraft.runtime.architecture;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Source-level boundary checks for the published module dependency direction. */
final class ArchitectureBoundaryTest {
    private static final Pattern CORE_FORBIDDEN = Pattern.compile(
            "(?m)^import (?:io\\.aeron\\.|io\\.hyperraft\\.(?:transport|storage|runtime|server|client)\\.|java\\.nio\\.file\\.)");
    private static final Pattern CONSENSUS_FORBIDDEN = Pattern.compile(
            "(?m)^import (?:io\\.aeron\\.|io\\.hyperraft\\.(?:transport|storage|runtime|server|client)\\.)");
    private static final Pattern TRANSPORT_FORBIDDEN = Pattern.compile(
            "(?m)^import io\\.hyperraft\\.(?:consensus|replication|runtime|server|client)\\.");

    @Test
    void domainAndTransportModules_obeyDependencyDirection() throws IOException {
        Path root = repositoryRoot();
        assertNoForbiddenImports(root, "hyperraft-core", CORE_FORBIDDEN);
        assertNoForbiddenImports(root, "hyperraft-consensus", CONSENSUS_FORBIDDEN);
        assertNoForbiddenImports(root, "hyperraft-transport", TRANSPORT_FORBIDDEN);
    }

    private static void assertNoForbiddenImports(Path root, String module, Pattern forbidden)
            throws IOException {
        Path sources = root.resolve(module).resolve("src/main/java");
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertFalse(forbidden.matcher(Files.readString(file)).find(),
                        () -> "forbidden import in " + root.relativize(file));
            }
        }
    }

    private static Path repositoryRoot() {
        Path candidate = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (candidate != null) {
            if (Files.exists(candidate.resolve("settings.gradle.kts"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("HyperRaft repository root not found");
    }
}
