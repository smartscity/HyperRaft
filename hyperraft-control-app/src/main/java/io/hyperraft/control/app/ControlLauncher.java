package io.hyperraft.control.app;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.api.ApiKeyAuthenticator;
import io.hyperraft.control.api.ControlProcess;
import io.hyperraft.control.api.ControlProcessConfig;
import io.hyperraft.control.operation.FileControlAuditSink;
import io.hyperraft.control.rebalance.RebalanceExecutionPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Standalone Control process entry point and deployment-only assembler.
 *
 * <p>This module alone knows Aeron configuration, TLS keystore loading, and
 * environment-supplied API key secrets. The Control application and domain
 * packages remain independent of those deployment mechanisms.
 */
public final class ControlLauncher {
    private ControlLauncher() {}

    public static void main(String[] arguments) {
        if (arguments.length != 1) {
            System.err.println("Usage: hyperraft-control-app <config.json>");
            System.exit(2);
            return;
        }
        try (Started running = open(ControlLaunchConfiguration.load(
                Path.of(arguments[0])))) {
            CountDownLatch shutdown = new CountDownLatch(1);
            Thread hook = new Thread(() -> {
                try {
                    running.close();
                } finally {
                    shutdown.countDown();
                }
            }, "hyperraft-control-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            running.process.start();
            shutdown.await();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            System.err.println("Control process interrupted");
            System.exit(1);
        } catch (Exception failure) {
            System.err.println("Control startup failed: "
                    + failure.getClass().getSimpleName());
            System.exit(1);
        }
    }

    private static Started open(ControlLaunchConfiguration input) throws Exception {
        ClusterId clusterId = new ClusterId(input.clusterId());
        Map<NodeId, Node> nodes = new HashMap<>();
        Map<NodeId, String> providers = new HashMap<>();
        for (var spec : input.nodes()) {
            NodeId id = new NodeId(spec.id());
            if (nodes.putIfAbsent(id, new Node(id,
                    new Endpoint(spec.host(), spec.port()))) != null) {
                throw new IllegalArgumentException("duplicate Node");
            }
            providers.put(id, "aeron");
        }
        Registry registry = new Registry(Map.of(clusterId, nodes.keySet()),
                nodes, providers);
        Set<GroupId> groups = new HashSet<>();
        for (String group : input.groups()) {
            if (!groups.add(new GroupId(group))) {
                throw new IllegalArgumentException("duplicate Group");
            }
        }
        Path metadata = Path.of(input.metadataDirectory());
        Map<String, ControlPrincipal> credentials = credentials(input, clusterId);
        SSLContext tls = tls(input.tls());
        var aeron = input.aeron();
        AeronTransportConfig transport = new AeronTransportConfig(aeron.directory(),
                aeron.peerStreamId(), aeron.outboundCapacity(),
                aeron.sendTimeoutMillis(), false);
        FileControlAuditSink audit = new FileControlAuditSink(metadata,
                64L * 1024L * 1024L);
        ControlClient client = null;
        try {
            client = new ControlClient(clusterId, registry, transport,
                    endpoint(input.reply()), aeron.maxPending());
            ControlProcessConfig config = ControlProcessConfig.builder()
                    .clusterId(clusterId).registry(registry).groups(groups)
                    .completeGroupInventory(input.completeGroupInventory())
                    .client(client).metadataDirectory(metadata)
                    .address(new InetSocketAddress(input.listen().host(),
                            input.listen().port()))
                    .tls(tls).authenticator(new ApiKeyAuthenticator(credentials))
                    .audit(audit)
                    .recoveryPrincipal(new ControlPrincipal("control-recovery",
                            Set.of(new RoleAssignment(Role.ADMIN,
                                    new ControlResource.Cluster(clusterId)))))
                    .adminTimeout(Duration.ofSeconds(5))
                    .reconciliationTimeout(Duration.ofSeconds(90))
                    .rebalancePolicy(new RebalanceExecutionPolicy(2, 1,
                            Duration.ofMillis(25), Duration.ofSeconds(10),
                            Duration.ofSeconds(20), Duration.ofSeconds(10),
                            Duration.ofSeconds(30)))
                    .operationWorkers(2).operationQueue(32).operationHistory(512)
                    .governance(input.governance())
                    .telemetryOrigins(input.telemetryOrigins().entrySet().stream()
                            .collect(java.util.stream.Collectors.toMap(
                                    entry -> new NodeId(entry.getKey()),
                                    entry -> java.net.URI.create(entry.getValue()))))
                    .httpWorkers(8).httpQueue(64).build();
            return new Started(new ControlProcess(config), client, audit);
        } catch (Exception failure) {
            if (client != null) {
                client.close();
            }
            audit.close();
            throw failure;
        }
    }

    private static Map<String, ControlPrincipal> credentials(
            ControlLaunchConfiguration input, ClusterId clusterId) {
        Map<String, ControlPrincipal> result = new HashMap<>();
        for (var grant : input.keys()) {
            String key = System.getenv(grant.credentialEnvironment());
            if (key == null || key.length() < 32) {
                throw new IllegalArgumentException("missing API key environment");
            }
            ControlResource scope = switch (grant.scopeKind()) {
                case "CLUSTER" -> new ControlResource.Cluster(clusterId);
                case "NODE" -> new ControlResource.Node(clusterId,
                        new NodeId(grant.scopeId()));
                case "GROUP" -> new ControlResource.Group(clusterId,
                        new GroupId(grant.scopeId()));
                default -> throw new IllegalArgumentException("invalid grant scope");
            };
            ControlPrincipal principal = new ControlPrincipal(grant.principalId(),
                    Set.of(new RoleAssignment(Role.valueOf(grant.role()), scope)));
            if (result.putIfAbsent(key, principal) != null) {
                throw new IllegalArgumentException("duplicate credential");
            }
        }
        return Map.copyOf(result);
    }

    private static SSLContext tls(ControlLaunchConfiguration.TlsSpec spec)
            throws Exception {
        String value = System.getenv(spec.passwordEnvironment());
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("missing TLS password environment");
        }
        char[] password = value.toCharArray();
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(Path.of(spec.keyStore()))) {
                store.load(input, password);
            }
            KeyManagerFactory managers = KeyManagerFactory.getInstance(
                    KeyManagerFactory.getDefaultAlgorithm());
            managers.init(store, password);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(managers.getKeyManagers(), null, null);
            return tls;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static Endpoint endpoint(ControlLaunchConfiguration.EndpointSpec spec) {
        return new Endpoint(spec.host(), spec.port());
    }

    private static final class Started implements AutoCloseable {
        private final ControlProcess process;
        private final ControlClient client;
        private final FileControlAuditSink audit;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Started(ControlProcess process, ControlClient client,
                        FileControlAuditSink audit) {
            this.process = process;
            this.client = client;
            this.audit = audit;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                process.close();
            } finally {
                try {
                    client.close();
                } finally {
                    audit.close();
                }
            }
        }
    }
}
