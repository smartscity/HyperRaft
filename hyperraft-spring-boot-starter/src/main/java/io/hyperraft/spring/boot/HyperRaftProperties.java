package io.hyperraft.spring.boot;

import io.hyperraft.transport.codec.CodecFormat;
import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@ConfigurationProperties(prefix = "hyperraft")
@Getter
@Setter
public class HyperRaftProperties {
    private final Cluster cluster = new Cluster();
    private final Node node = new Node();
    private final Election election = new Election();
    private final Transport transport = new Transport();
    private final Storage storage = new Storage();
    private final Governance governance = new Governance();
    private CodecFormat codec = CodecFormat.RECORD;
    private String groupId;
    private List<Group> groups = new ArrayList<>();
    private Map<String, String> peers = new LinkedHashMap<>();

    @Getter
    @Setter
    public static class Cluster {
        private String id;
    }

    @Getter
    @Setter
    public static class Node {
        private String id;
        private String endpoint;
    }

    @Getter
    @Setter
    public static class Group {
        private String groupId;
        private List<String> voters = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Election {
        private Duration timeoutMin = Duration.ofMillis(300);
        private Duration timeoutMax = Duration.ofMillis(600);
        private Duration heartbeatInterval = Duration.ofMillis(100);
    }

    @Getter
    @Setter
    public static class Transport {
        private String provider = "aeron";
        private String aeronDirectory;
        private boolean embeddedDriver = true;
        private int peerStreamId = 2001;
        private int outboundCapacity = 2048;
        private long sendTimeoutMillis = 2000;
    }

    @Getter
    @Setter
    public static class Storage {
        private String directory = "./data";
        private int segmentBytes = 16 * 1024 * 1024;
    }

    /**
     * Optional explicit enrollment; absent authority preserves unmanaged startup.
     */
    @Getter
    @Setter
    public static class Governance {
        private java.util.UUID authorityId;
        private boolean initialize;
    }
}
