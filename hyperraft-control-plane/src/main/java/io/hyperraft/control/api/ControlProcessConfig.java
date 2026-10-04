package io.hyperraft.control.api;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.operation.ControlAuditSink;
import io.hyperraft.control.rebalance.RebalanceExecutionPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.discovery.Registry;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import javax.net.ssl.SSLContext;
import lombok.Builder;

/**
 * Explicit deployment inputs and bounds for an optional Control process.
 *
 * <p>The caller owns the supplied {@link ControlClient}, TLS identity,
 * authenticator, and audit destination. The process owns its own listener,
 * operation lane, Rebalance lane, and local metadata lock.
 */
@Builder
public record ControlProcessConfig(ClusterId clusterId, Registry registry,
                                   Set<GroupId> groups, boolean completeGroupInventory,
                                   ControlClient client,
                                   Path metadataDirectory, InetSocketAddress address,
                                   SSLContext tls, AdminAuthenticator authenticator,
                                   ControlAuditSink audit,
                                   ControlPrincipal recoveryPrincipal,
                                   Duration adminTimeout,
                                   Duration reconciliationTimeout,
                                   RebalanceExecutionPolicy rebalancePolicy,
                                   int operationWorkers, int operationQueue,
                                   int operationHistory, int httpWorkers,
                                   int httpQueue) {
    public ControlProcessConfig {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(groups, "groups");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(metadataDirectory, "metadataDirectory");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(tls, "tls");
        Objects.requireNonNull(authenticator, "authenticator");
        Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(recoveryPrincipal, "recoveryPrincipal");
        Objects.requireNonNull(adminTimeout, "adminTimeout");
        Objects.requireNonNull(reconciliationTimeout, "reconciliationTimeout");
        Objects.requireNonNull(rebalancePolicy, "rebalancePolicy");
        groups = Set.copyOf(groups);
        if (groups.isEmpty() || groups.size() > 10_000
                || !client.nodes().equals(registry.clusterNodes().get(clusterId))
                || adminTimeout.isNegative() || adminTimeout.isZero()
                || reconciliationTimeout.isNegative() || reconciliationTimeout.isZero()
                || operationWorkers < 1 || operationQueue < 1
                || operationHistory < operationWorkers + operationQueue
                || operationHistory > 4096 || httpWorkers < 1 || httpQueue < 1) {
            throw new IllegalArgumentException("invalid Control process bounds");
        }
    }
}
