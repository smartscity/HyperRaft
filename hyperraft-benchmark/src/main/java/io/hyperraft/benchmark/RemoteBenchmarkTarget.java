package io.hyperraft.benchmark;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.io.IOException;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Adapts independent servers to the shared load and verification contract.
 *
 * <p>Owns only the Client process MediaDriver, pinned observed server identities,
 * and a phase-boundary journal. HTTP observations have byte and time bounds;
 * benchmark traffic and replies use the normal Aeron UDP Client API.
 */
final class RemoteBenchmarkTarget extends BenchmarkTarget {
    private final BenchmarkDeployment deployment;
    private final MediaDriver driver;
    private final AeronTransportConfig transport;
    private final Path journal;
    private final Map<NodeId, Long> processIds = new LinkedHashMap<>();

    RemoteBenchmarkTarget(BenchmarkDeployment deployment, Path journal) {
        this.deployment = deployment;
        this.journal = journal;
        String directory = deployment.root().resolve("aeron").toString();
        transport = new AeronTransportConfig(directory, 2001, 2048, 2000, false);
        driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                .dirDeleteOnShutdown(true));
    }

    @Override
    List<GroupId> groups() {
        return deployment.groupIds();
    }

    @Override
    List<NodeId> nodes() {
        return deployment.nodeIds();
    }

    @Override
    HyperRaftClient client(int maxInflight) {
        return HyperRaftClient.builder().clusterId(deployment.clusterId())
                .discovery(deployment.discovery()).bootstrapNodes(nodes())
                .replyEndpoint(deployment.replyEndpoint()).transport(transport)
                .commandCodec(new CounterCodec()).maxInflightRequests(maxInflight)
                .defaultTimeout(Duration.ofSeconds(30)).build();
    }

    @Override
    List<ReplicaSample> observations() {
        List<ReplicaSample> samples = new ArrayList<>();
        for (var server : deployment.servers()) {
            Properties data = observe(server);
            for (GroupId group : groups()) {
                String prefix = group.value() + ".";
                String failure = required(data, prefix + "failure");
                samples.add(new ReplicaSample(server.node().nodeId(), group,
                        required(data, prefix + "role"), number(data, prefix + "term"),
                        number(data, prefix + "electionRound"), number(data, prefix + "committed"),
                        number(data, prefix + "applied"), bool(data, prefix + "running"),
                        failure.isEmpty() ? null : failure,
                        Math.toIntExact(number(data, prefix + "pendingWrites")),
                        bool(data, prefix + "pendingApply"), number(data, prefix + "counter")));
            }
        }
        return List.copyOf(samples);
    }

    private Properties observe(BenchmarkDeployment.ServerEndpoint server) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create("http://" + server.node().endpoint().host()
                    + ":" + server.controlPort() + "/status").toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(2000);
            connection.setRequestProperty("X-Benchmark-Token", deployment.token());
            if (connection.getResponseCode() != 200) {
                throw new IOException("diagnostics HTTP " + connection.getResponseCode());
            }
            byte[] bytes;
            try (var input = connection.getInputStream()) {
                bytes = input.readNBytes(1_048_577);
            }
            if (bytes.length > 1_048_576) {
                throw new IOException("oversized diagnostics");
            }
            Properties data = new Properties();
            data.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
            NodeId node = server.node().nodeId();
            long pid = number(data, "pid");
            Long previous = processIds.putIfAbsent(node, pid);
            if (!required(data, "runId").equals(deployment.runId())
                    || !required(data, "node").equals(node.value())
                    || number(data, "groups") != groups().size() || pid < 1
                    || previous != null && previous != pid) {
                throw new IOException("server identity changed or mismatched");
            }
            return data;
        } catch (IOException failure) {
            throw new IllegalStateException("cannot observe " + server.node().nodeId(), failure);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Override
    void checkpoint(String phase) {
        List<Map<String, String>> servers = new ArrayList<>();
        for (var server : deployment.servers()) {
            Properties observed = observe(server);
            Map<String, String> values = new LinkedHashMap<>();
            observed.stringPropertyNames().stream().sorted().forEach(key ->
                    values.put(key, observed.getProperty(key)));
            servers.add(values);
        }
        try {
            Files.writeString(journal, BenchmarkReporter.json(Map.of("phase", phase,
                    "timestamp", Instant.now().toString(), "servers", servers,
                    "client", ProcessTelemetry.capture())) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException failure) {
            throw new IllegalStateException("cannot retain phase observations", failure);
        }
    }

    private static String required(Properties data, String key) {
        String value = data.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("missing observation " + key);
        }
        return value;
    }

    private static long number(Properties data, String key) {
        return Long.parseLong(required(data, key));
    }

    private static boolean bool(Properties data, String key) {
        String value = required(data, key);
        if (!value.equals("true") && !value.equals("false")) {
            throw new IllegalArgumentException("invalid boolean observation " + key);
        }
        return Boolean.parseBoolean(value);
    }

    @Override
    public void close() {
        driver.close();
    }
}
