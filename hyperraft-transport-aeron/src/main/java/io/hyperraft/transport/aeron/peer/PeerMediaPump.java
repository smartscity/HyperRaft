package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.driver.Configuration;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.agrona.concurrent.AgentInvoker;

/**
 * Selects the caller of the embedded media driver for one peer transport.
 *
 * <p>The peer worker drives an invoked driver between bounded polls. Aeron's
 * synchronous registration also needs to invoke it while waiting for the
 * driver response. Startup, registration, media work and close share the
 * transport lifecycle monitor. External drivers stay under their own owner.
 */
final class PeerMediaPump {
    private final boolean coordinated;
    private AgentInvoker invoker;

    PeerMediaPump(boolean coordinated) {
        this.coordinated = coordinated;
    }

    /**
     * Honors a supplied shared idle strategy and the system override.
     */
    boolean select(MediaDriver.Context context) {
        if (!coordinated || context.sharedIdleStrategy() != null
                || System.getProperty(Configuration.SHARED_IDLE_STRATEGY_PROP_NAME) != null) {
            return false;
        }
        context.threadingMode(ThreadingMode.INVOKER);
        return true;
    }

    /**
     * Binds the invoker before any subscription or publication registration.
     */
    void bind(MediaDriver driver, Aeron.Context client) {
        invoker = driver.sharedAgentInvoker();
        if (invoker != null) {
            client.useConductorAgentInvoker(true).driverAgentInvoker(invoker);
        }
    }

    boolean invoked() {
        return invoker != null;
    }

    /**
     * Reports native work only. Protocol delivery still requires an admitted
     * controlled fragment. A terminated driver cannot serve new requests.
     */
    boolean advance(Aeron client) {
        int work = invoker.invoke();
        AgentInvoker conductor = client.conductorAgentInvoker();
        work += conductor.invoke();
        if (!invoker.isRunning() || !conductor.isRunning()) {
            throw new IllegalStateException("Embedded peer media driver stopped");
        }
        return work > 0;
    }
}
