package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileControlAuditSinkTest {
    @TempDir
    Path directory;

    @Test
    void writesCredentialFreeRecordsAndRotatesAtBound() throws Exception {
        ClusterId cluster = new ClusterId("cluster");
        ControlResource.Group group = new ControlResource.Group(cluster,
                new GroupId("group"));
        try (FileControlAuditSink audit = new FileControlAuditSink(directory, 1024)) {
            for (int index = 0; index < 20; index++) {
                audit.record(new ControlAuditEvent(Instant.now(), "operator",
                        Permission.SNAPSHOT_TRIGGER, group, OperationId.create(),
                        OperationStatus.SUCCEEDED));
            }
        }
        Path current = directory.resolve("control-audit.log");
        Path prior = directory.resolve("control-audit.log.1");
        assertTrue(Files.size(current) <= 1024);
        assertTrue(Files.size(prior) <= 1024);
        String text = Files.readString(current) + Files.readString(prior);
        assertTrue(text.contains("SNAPSHOT_TRIGGER"));
        assertTrue(text.contains("SUCCEEDED"));
        assertFalse(text.contains("operator"));
        assertFalse(text.contains("Bearer"));
    }
}
