package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import java.lang.instrument.Instrumentation;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Intercepts the existing send path only in the explicit deep diagnostic profile.
 *
 * <p>No advice changes arguments, returns or protocol state. Per-call observations
 * include nested work; offline interval partitioning prevents double counting.
 */
public final class SendPathStageAgent {
    private SendPathStageAgent() {}

    /**
     * Installs pinned-runtime observations; ordinary runs do not install this agent.
     */
    public static void install(Instrumentation instrumentation) {
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("io.hyperraft.runtime.replica.ReplicaRuntime"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Span.class).on(named("step")))
                        .visit(Advice.to(AckAdmission.class).on(named("onPeerMessage"))))
                .type(named("io.hyperraft.runtime.replica.ReplicaProtocol"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(AckHandling.class).on(named("receive"))))
                .type(named("io.hyperraft.runtime.replica.ReplicaAgent"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(named("step"))))
                // Caller-driven network work is not idle merely because it is
                // outside ReplicaRuntime.step. Keep the original owner spans.
                .type(named("io.hyperraft.transport.aeron.peer.AeronPeerDuty"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(namedOneOf("poll", "drain"))))
                .type(named("io.hyperraft.runtime.replica.ReplicaSchedule"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(
                        namedOneOf("signal", "claim", "finish", "nextDeadlineNanos"))))
                .type(named("io.hyperraft.runtime.replica.ReplicaStorage"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(
                        named("complete").and(t.getDeclaredMethods().filter(named("complete")
                                .and(takesArguments(boolean.class))).isEmpty()
                                ? takesArguments(0) : takesArguments(boolean.class)))))
                .type(named("io.hyperraft.runtime.replica.ReplicaInbox"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(
                        namedOneOf("drainAcknowledgement", "drainAhead", "drainBatch")))
                        .visit(Advice.to(AckAdmission.class).on(named("receive"))))
                .type(named("io.hyperraft.runtime.replica.LeaderReplicationFlow"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Span.class).on(namedOneOf("prepareAppend", "sendAppend", "heartbeat", "advanceCommit")))
                        .visit(Advice.to(AcceptedMemory.class).on(named("acceptedReplication").and(takesArguments(1))))
                        .visit(Advice.to(Pump.class).on(named("pump"))))
                .type(named("io.hyperraft.runtime.replica.LeaderReplicationSession"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Span.class).on(namedOneOf("readBatch", "next")))
                        .visit(Advice.to(Memory.class).on(named("tryNextInMemory")))
                        .visit(Advice.to(Window.class).on(namedOneOf("track", "acknowledge", "start", "promoteDurable")))
                        .visit(Advice.to(Gate.class).on(named("readyForAppend"))))
                .type(named("io.hyperraft.runtime.replica.PeerSendQueue"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Offer.class).on(named("offer")))
                        .visit(Advice.to(Poll.class).on(named("poll"))))
                .type(named("io.hyperraft.runtime.replica.ReplicaPeerChannel"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Publication.class).on(named("replicate"))))
                .type(named("com.alipay.sofa.jraft.core.Replicator"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(JPreparation.class).on(
                        named("sendEntries").and(takesArguments(1)))))
                .type(named("com.alipay.sofa.jraft.storage.impl.LogManagerImpl"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Span.class).on(
                        named("appendEntries").and(takesArguments(2)).or(named("getEntry")))))
                .type(named("com.alipay.sofa.jraft.rpc.impl.core.DefaultRaftClientService"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(JPublication.class).on(
                        named("appendEntries").and(takesArguments(4)))))
                .installOn(instrumentation);
    }

    public static class AckAdmission {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.Origin("#t.#m") String stage,
                @Advice.Argument(0) io.hyperraft.transport.peer.PeerMessage message) {
            return SendPathProbe.acknowledgement(stage, message);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample,
                @Advice.Return io.hyperraft.transport.peer.PeerAdmission result,
                @Advice.Thrown Throwable failure) {
            if (sample != null) {
                sample.allowed = result == io.hyperraft.transport.peer.PeerAdmission.ACCEPTED;
            }
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class AckHandling {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(
                @Advice.Argument(0) io.hyperraft.transport.peer.PeerMessage message) {
            return SendPathProbe.acknowledgement("H_ACK_HANDLE", message);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class Span {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.Origin("#t.#m") String stage) {
            return SendPathProbe.begin(stage);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class Pump {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.This Object flow) {
            SendPathProbe.Sample sample = SendPathProbe.begin("H_PUMP");
            SendPathProbe.pump(flow);
            return sample;
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class Memory {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.Argument(0) NodeId peer) {
            var sample = SendPathProbe.begin("H_MEMORY");
            if (sample != null) {
                sample.peer = peer.value();
            }
            return sample;
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample,
                @Advice.Return Replication request, @Advice.Thrown Throwable failure) {
            if (sample != null && request != null) {
                sample.firstIndex = request.prevLogIndex() + 1;
                sample.lastIndex = request.prevLogIndex() + request.entries().size();
            }
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class AcceptedMemory {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.Argument(0) NodeId peer) {
            var sample = SendPathProbe.begin("H_ACCEPTED_MEMORY");
            if (sample != null) {
                sample.peer = peer.value();
            }
            return sample;
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample,
                @Advice.Return Replication request, @Advice.Thrown Throwable failure) {
            if (sample != null && request != null) {
                sample.firstIndex = request.prevLogIndex() + 1;
                sample.lastIndex = request.prevLogIndex() + request.entries().size();
            }
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class Window {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object session) {
            SendPathProbe.windows(session);
        }
    }

    public static class Gate {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) NodeId peer, @Advice.Return boolean ready) {
            SendPathProbe.point("GATE_APPEND", peer, ready);
        }
    }

    public static class Offer {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) NodeId peer) {
            SendPathProbe.point("QUEUE_STATE", peer, true);
        }
    }

    public static class Poll {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Return NodeId peer) {
            SendPathProbe.point("QUEUE_STATE", peer, false);
        }
    }

    public static class Publication {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.Argument(0) NodeId peer,
                @Advice.Argument(1) long id, @Advice.Argument(2) Replication request) {
            return SendPathProbe.publication(peer, id, request);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class JPreparation {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(@Advice.This Object replicator) {
            return SendPathProbe.jraftPreparation(replicator);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }

    public static class JPublication {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static SendPathProbe.Sample enter(
                @Advice.Argument(1) com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesRequest request) {
            var sample = SendPathProbe.begin("J_PUBLICATION");
            if (sample != null) {
                sample.node = request.getServerId();
                sample.peer = request.getPeerId();
                sample.term = request.getTerm();
                sample.firstIndex = request.getPrevLogIndex() + 1;
                sample.lastIndex = request.getPrevLogIndex() + request.getEntriesCount();
            }
            return sample;
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter SendPathProbe.Sample sample, @Advice.Thrown Throwable failure) {
            SendPathProbe.finish(sample, failure);
        }
    }
}
