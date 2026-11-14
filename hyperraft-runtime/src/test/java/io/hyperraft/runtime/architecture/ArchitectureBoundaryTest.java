package io.hyperraft.runtime.architecture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Source-level boundary checks for the published module dependency direction. */
final class ArchitectureBoundaryTest {
    private static final Pattern CORE_FORBIDDEN =
            Pattern.compile(
                    "(?m)^import"
                        + " (?:io\\.aeron\\.|io\\.hyperraft\\.(?:transport|storage|runtime|server|client)\\.|java\\.nio\\.file\\.)");
    private static final Pattern CONSENSUS_FORBIDDEN =
            Pattern.compile(
                    "(?m)^import"
                        + " (?:io\\.aeron\\.|io\\.hyperraft\\.(?:transport|storage|runtime|server|client)\\.)");
    private static final Pattern TRANSPORT_FORBIDDEN =
            Pattern.compile(
                    "(?m)^import"
                        + " io\\.hyperraft\\.(?:consensus|replication|runtime|server|client)\\.");

    @Test
    void domainAndTransportModules_obeyDependencyDirection() throws IOException {
        Path root = repositoryRoot();
        assertNoForbiddenImports(root, "hyperraft-core", CORE_FORBIDDEN);
        assertNoForbiddenImports(root, "hyperraft-consensus", CONSENSUS_FORBIDDEN);
        assertNoForbiddenImports(root, "hyperraft-transport", TRANSPORT_FORBIDDEN);
    }

    @Test
    void peerIngressHandsOffToBoundedInboxBeforeSingleReplicaDispatcher() throws IOException {
        Path root = repositoryRoot();
        String runtime =
                Files.readString(
                        root.resolve(
                                "hyperraft-runtime/src/main/java/"
                                        + "io/hyperraft/runtime/replica/ReplicaRuntime.java"));
        String agent =
                Files.readString(
                        root.resolve(
                                "hyperraft-runtime/src/main/java/"
                                        + "io/hyperraft/runtime/replica/ReplicaAgent.java"));
        String dispatcher =
                Files.readString(
                        root.resolve(
                                "hyperraft-runtime/src/main/java/"
                                        + "io/hyperraft/runtime/replica/ReplicaDispatcher.java"));
        String generation = Files.readString(root.resolve(
                "hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaDispatchGeneration.java"));
        String schedule = Files.readString(root.resolve(
                "hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaSchedule.java"));
        String aeron =
                Files.readString(
                        root.resolve(
                                "hyperraft-transport-aeron/src/main/java/"
                                    + "io/hyperraft/transport/aeron/peer/AeronPeerDuty.java"));

        assertTrue(runtime.contains("return agent.receive(message)"));
        assertFalse(runtime.contains("ArrayBlockingQueue<PeerMessage>"));
        assertTrue(agent.contains("return inbox.receive(message)"));
        assertTrue(dispatcher.contains("generation.start(resources)"));
        assertTrue(generation.contains("executor.submit(this::run)"));
        assertTrue(generation.contains("replica.step()"));
        assertFalse(generation.contains("Executors."));
        assertFalse(schedule.contains("replica.step()"), "scheduler never acquires the protocol owner lock");
        assertFalse(schedule.contains("replica.nextDeadlineNanos()"));
        int decode = aeron.indexOf("PeerProtocolCodec.decode(bytes)");
        int admit = aeron.indexOf("inbound.admit(message)");
        assertTrue(decode >= 0 && admit > decode,
                "Aeron must decode before handing the message to the bounded ingress");
        assertFalse(aeron.contains("io.hyperraft.runtime."));
    }

    @Test
    void implementationPackagesDoNotDependBackOnTheirOrchestrators() throws IOException {
        Path root = repositoryRoot();
        assertPackageBoundary(
                root,
                "hyperraft-runtime",
                "io/hyperraft/runtime/replica/election",
                "io\\.hyperraft\\.runtime\\.replica\\.(?!election\\.)");
        assertPackageBoundary(
                root,
                "hyperraft-runtime",
                "io/hyperraft/runtime/replica/readindex",
                "io\\.hyperraft\\.runtime\\.replica\\.(?!readindex\\.)");
        assertPackageBoundary(
                root,
                "hyperraft-client",
                "io/hyperraft/client/routing",
                "io\\.hyperraft\\.client\\.(?!routing\\.)");
        assertPackageBoundary(
                root,
                "hyperraft-client",
                "io/hyperraft/client/channel",
                "io\\.hyperraft\\.client\\.(?!channel\\.)");
        assertPackageBoundary(
                root,
                "hyperraft-client",
                "io/hyperraft/client/request",
                "io\\.hyperraft\\.client\\.(?:ClientAssembler|ClientSession|ClientConfiguration|HyperRaftClient)\\b");
        assertPackageBoundary(
                root,
                "hyperraft-server",
                "io/hyperraft/server/rpc",
                "io\\.hyperraft\\.server\\.(?:HyperRaftServer|ServerAssembler|HostedReplicas|ServerLifecycle)\\b");
        assertPackageBoundary(
                root,
                "hyperraft-transport",
                "io/hyperraft/transport/codec/record",
                "io\\.hyperraft\\.transport\\.codec\\.(?!record\\.)");
    }

    @Test
    void disruptorTypesRemainInsideTheToolsMailboxAdapter() throws IOException {
        Path root = repositoryRoot();
        Pattern disruptor = Pattern.compile("(?m)^import (?:static )?com\\.lmax\\.disruptor\\.");
        try (Stream<Path> modules = Files.list(root)) {
            for (Path module :
                    modules.filter(path -> path.getFileName().toString().startsWith("hyperraft-"))
                            .toList()) {
                Path sources = module.resolve("src/main/java");
                if (!Files.isDirectory(sources)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(sources)) {
                    for (Path file :
                            files.filter(path -> path.toString().endsWith(".java")).toList()) {
                        boolean mailboxAdapter =
                                module.getFileName().toString().equals("hyperraft-tools")
                                        && file.startsWith(
                                                sources.resolve(
                                                        "io/hyperraft/tools/concurrent/mailbox"));
                        if (!mailboxAdapter) {
                            assertFalse(
                                    disruptor.matcher(Files.readString(file)).find(),
                                    () ->
                                            "Disruptor import outside Tools mailbox adapter: "
                                                    + root.relativize(file));
                        }
                    }
                }
            }
        }
    }

    private static void assertPackageBoundary(
            Path root, String module, String packagePath, String forbiddenImports)
            throws IOException {
        Path sources = root.resolve(module).resolve("src/main/java").resolve(packagePath);
        assertTrue(Files.isDirectory(sources), () -> "missing package: " + sources);
        Pattern forbidden = Pattern.compile("(?m)^import (?:static )?(?:" + forbiddenImports + ")");
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertFalse(
                        forbidden.matcher(Files.readString(file)).find(),
                        () -> "reverse package dependency in " + root.relativize(file));
            }
        }
    }

    private static void assertNoForbiddenImports(Path root, String module, Pattern forbidden)
            throws IOException {
        Path sources = root.resolve(module).resolve("src/main/java");
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertFalse(
                        forbidden.matcher(Files.readString(file)).find(),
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
