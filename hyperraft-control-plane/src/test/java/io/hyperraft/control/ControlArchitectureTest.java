package io.hyperraft.control;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks compiled dependency direction at the Control module boundary.
 */
class ControlArchitectureTest {
    @Test
    void productionControlDoesNotLinkRuntimeServerAeronOrSpring() throws Exception {
        Path classes = Path.of("build/classes/java/main");
        try (var files = Files.walk(classes)) {
            var bytecode = files.filter(path -> path.toString().endsWith(".class"))
                    .toList();
            assertFalse(bytecode.isEmpty());
            for (Path file : bytecode) {
                String constants = new String(Files.readAllBytes(file),
                        StandardCharsets.ISO_8859_1);
                assertFalse(constants.contains("io/hyperraft/runtime/"), file.toString());
                assertFalse(constants.contains("io/hyperraft/server/"), file.toString());
                assertFalse(constants.contains("io/hyperraft/transport/aeron/"),
                        file.toString());
                assertFalse(constants.contains("org/springframework/"), file.toString());
            }
        }
    }

    @Test
    void purePlannerDoesNotLinkClientOrInfrastructure() throws Exception {
        Path placement = Path.of("build/classes/java/main/io/hyperraft/control/placement");
        assertTrue(Files.isDirectory(placement));
        try (var files = Files.walk(placement)) {
            for (Path file : files.filter(path -> path.toString()
                    .endsWith(".class")).toList()) {
                String constants = new String(Files.readAllBytes(file),
                        StandardCharsets.ISO_8859_1);
                assertFalse(constants.contains("io/hyperraft/client/"), file.toString());
                assertFalse(constants.contains("io/hyperraft/discovery/"), file.toString());
                assertFalse(constants.contains("io/hyperraft/control/rebalance/"),
                        file.toString());
            }
        }
    }
}
