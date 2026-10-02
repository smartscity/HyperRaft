package io.hyperraft.spring.boot;

import io.hyperraft.server.HyperRaftServer;
import java.util.Objects;
import org.springframework.context.SmartLifecycle;

public final class HyperRaftLifecycle implements SmartLifecycle {
    private final HyperRaftServer server;

    public HyperRaftLifecycle(HyperRaftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public void start() {
        server.start();
    }

    @Override
    public void stop() {
        server.stop();
    }

    @Override
    public boolean isRunning() {
        return server.running();
    }
}
