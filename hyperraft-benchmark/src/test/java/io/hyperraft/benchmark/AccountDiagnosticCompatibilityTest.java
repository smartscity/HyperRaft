package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AccountDiagnosticCompatibilityTest {
    @Test
    void sbeStageAndColdDiagnosticsRejectBeforeCreatingAWorkload(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        String codec = System.getProperty(AccountBenchmarkCodecs.PROPERTY);
        String diagnostics = System.getProperty("hyperraft.diagnostics");
        try {
            System.setProperty(AccountBenchmarkCodecs.PROPERTY, "SBE");
            System.setProperty("hyperraft.diagnostics", "true");
            String[] arguments = {"HYPERRAFT", directory.resolve("output").toString(),
                    directory.resolve("data").toString()};
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> NormalStageCase.main(arguments)).getMessage().contains("agent-free matched matrix"));
            assertThrows(IllegalArgumentException.class, () -> NormalSingleWriteCase.main(arguments));
            assertThrows(IllegalArgumentException.class,
                    () -> BenchmarkRecording.startStages(directory.resolve("recording/stages.jfr")));
            try (var files = Files.list(directory)) {
                assertEquals(0, files.count());
            }
            System.setProperty("hyperraft.diagnostics", "false");
            assertDoesNotThrow(BenchmarkRecording::requireSupportedAccountDiagnostics);
            System.setProperty(AccountBenchmarkCodecs.PROPERTY, "LEGACY");
            System.setProperty("hyperraft.diagnostics", "true");
            assertDoesNotThrow(BenchmarkRecording::requireSupportedAccountDiagnostics);
        } finally {
            restore(AccountBenchmarkCodecs.PROPERTY, codec);
            restore("hyperraft.diagnostics", diagnostics);
        }
    }

    private static void restore(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
