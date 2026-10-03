package io.hyperraft.control.placement;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Enforces the pure Placement module boundary in the source tree.
 */
final class PlacementArchitectureTest {
    private static final Pattern FORBIDDEN_PLACEMENT_IMPORT = Pattern.compile(
            "(?m)^import (?:io\\.aeron\\.|io\\.hyperraft\\.(?:runtime|server|"
                    + "transport|storage|consensus|replication|discovery|client)\\.|"
                    + "java\\.(?:nio\\.file|net)\\.)");
    private static final Pattern FORBIDDEN_EFFECT = Pattern.compile(
            "\\b(?:new Thread|Executors\\.|ExecutorService|"
                    + "addLearner\\(|promoteLearner\\(|removeVoter\\(|"
                    + "createReplica\\(|destroyReplica\\(|transferLeadershipTo\\()"
    );

    @Test
    void placementDependsOnlyOnCoreAndDoesNotExecuteMigration() throws IOException {
        Path root = repositoryRoot();
        Path sources = root.resolve("hyperraft-control-plane/src/main/java/io/hyperraft/control/placement");
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                assertFalse(FORBIDDEN_PLACEMENT_IMPORT.matcher(source).find(),
                        () -> "Placement imports implementation dependency: " + file);
                assertFalse(FORBIDDEN_EFFECT.matcher(source).find(),
                        () -> "Placement performs lifecycle or migration effect: " + file);
                assertFalse(source.contains("import io.hyperraft.core.membership"),
                        () -> "Placement couples to actual Membership: " + file);
            }
        }
        String gradle = Files.readString(root.resolve("hyperraft-control-plane/build.gradle.kts"));
        assertTrue(gradle.contains("project(\":hyperraft-core\")"));
        assertFalse(gradle.contains("project(\":hyperraft-runtime\")"));
        assertFalse(gradle.contains("project(\":hyperraft-transport-aeron\")"));
    }

    @Test
    void coreDoesNotDependUpwardOnPlacement() throws IOException {
        Path sources = repositoryRoot().resolve("hyperraft-core/src/main/java");
        Pattern reverse = Pattern.compile("(?m)^import io\\.hyperraft\\.control\\.");
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertFalse(reverse.matcher(Files.readString(file)).find(),
                        () -> "Core imports Control Plane: " + file);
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
