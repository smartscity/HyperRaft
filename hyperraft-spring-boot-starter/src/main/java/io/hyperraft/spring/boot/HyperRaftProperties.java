package io.hyperraft.spring.boot;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "hyperraft")
public class HyperRaftProperties {
    private final Cluster cluster = new Cluster();
    private final Node node = new Node();
    private final Election election = new Election();
    private final Transport transport = new Transport();
    private final Storage storage = new Storage();
    private String groupId;
    private List<Group> groups = new ArrayList<>();
    private Map<String, String> peers = new LinkedHashMap<>();

    public Cluster getCluster() { return cluster; }
    public Node getNode() { return node; }
    public Election getElection() { return election; }
    public Transport getTransport() { return transport; }
    public Storage getStorage() { return storage; }
    public String getGroupId() { return groupId; }
    public void setGroupId(String groupId) { this.groupId = groupId; }
    public List<Group> getGroups() { return groups; }
    public void setGroups(List<Group> groups) { this.groups = groups; }
    public Map<String, String> getPeers() { return peers; }
    public void setPeers(Map<String, String> peers) { this.peers = peers; }

    public static class Cluster {
        private String id;
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
    }

    public static class Node {
        private String id;
        private String endpoint;
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    }

    public static class Group {
        private String groupId;
        private List<String> voters = new ArrayList<>();
        public String getGroupId() { return groupId; }
        public void setGroupId(String groupId) { this.groupId = groupId; }
        public List<String> getVoters() { return voters; }
        public void setVoters(List<String> voters) { this.voters = voters; }
    }

    public static class Election {
        private Duration timeoutMin = Duration.ofMillis(300);
        private Duration timeoutMax = Duration.ofMillis(600);
        private Duration heartbeatInterval = Duration.ofMillis(100);
        public Duration getTimeoutMin() { return timeoutMin; }
        public void setTimeoutMin(Duration timeoutMin) { this.timeoutMin = timeoutMin; }
        public Duration getTimeoutMax() { return timeoutMax; }
        public void setTimeoutMax(Duration timeoutMax) { this.timeoutMax = timeoutMax; }
        public Duration getHeartbeatInterval() { return heartbeatInterval; }
        public void setHeartbeatInterval(Duration heartbeatInterval) {
            this.heartbeatInterval = heartbeatInterval;
        }
    }

    public static class Transport {
        private String provider = "aeron";
        private String aeronDirectory;
        private boolean embeddedDriver = true;
        private int peerStreamId = 2001;
        private int outboundCapacity = 2048;
        private long sendTimeoutMillis = 2000;
        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
        public String getAeronDirectory() { return aeronDirectory; }
        public void setAeronDirectory(String aeronDirectory) {
            this.aeronDirectory = aeronDirectory;
        }
        public boolean isEmbeddedDriver() { return embeddedDriver; }
        public void setEmbeddedDriver(boolean embeddedDriver) {
            this.embeddedDriver = embeddedDriver;
        }
        public int getPeerStreamId() { return peerStreamId; }
        public void setPeerStreamId(int peerStreamId) { this.peerStreamId = peerStreamId; }
        public int getOutboundCapacity() { return outboundCapacity; }
        public void setOutboundCapacity(int outboundCapacity) {
            this.outboundCapacity = outboundCapacity;
        }
        public long getSendTimeoutMillis() { return sendTimeoutMillis; }
        public void setSendTimeoutMillis(long sendTimeoutMillis) {
            this.sendTimeoutMillis = sendTimeoutMillis;
        }
    }

    public static class Storage {
        private String directory = "./data";
        public String getDirectory() { return directory; }
        public void setDirectory(String directory) { this.directory = directory; }
    }
}
