package io.hyperraft.benchmark.diagnostics;

import java.lang.instrument.Instrumentation;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import static net.bytebuddy.matcher.ElementMatchers.isConstructor;
import static net.bytebuddy.matcher.ElementMatchers.named;

/**
 * Observes existing outbound lifecycle methods without adding production hooks.
 *
 * <p>The old send entry is selected only when sendEncoded is absent. Successful
 * claim reservation is never a publication marker: commit is observed after its
 * real return, and offer is observed only after a positive original result.
 */
public final class OutboundPublicationStageAgent {
    private OutboundPublicationStageAgent() {
    }

    /**
     * Installs observers only for the explicit send-path diagnostic profile.
     */
    public static void install(Instrumentation instrumentation) {
        OutboundPublicationProbe.initialize();
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("io.hyperraft.transport.aeron.peer.AeronPeerOutbound"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Admission.class).on(named(
                        t.getDeclaredMethods().filter(named("sendEncoded")).isEmpty() ? "send" : "sendEncoded"))))
                .type(named("io.hyperraft.transport.aeron.peer.AeronFrameSender$Frame"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Frame.class).on(isConstructor()))
                        .visit(Advice.to(Close.class).on(named("close"))))
                .type(named("io.hyperraft.transport.aeron.peer.AeronFrameSender"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Attempt.class).on(named("trySend")))
                        .visit(Advice.to(Offer.class).on(named("offer"))))
                .type(named("io.hyperraft.transport.peer.PeerProtocolCodec$Encoding"))
                .transform((b, t, l, m, d) -> b.visit(Advice.to(Encoding.class).on(named("writeTo"))))
                .type(named("io.aeron.logbuffer.BufferClaim"))
                .transform((b, t, l, m, d) -> b
                        .visit(Advice.to(Commit.class).on(named("commit")))
                        .visit(Advice.to(Abort.class).on(named("abort"))))
                .installOn(instrumentation);
    }

    public static class Admission {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static OutboundPublicationProbe.Admission enter(@Advice.Argument(0) Object target) {
            return OutboundPublicationProbe.admission(target);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter OutboundPublicationProbe.Admission admission,
                @Advice.Thrown Throwable failure) {
            OutboundPublicationProbe.admitted(admission, failure);
        }
    }

    public static class Frame {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object frame, @Advice.Argument(0) Object encoding) {
            OutboundPublicationProbe.frame(frame, encoding);
        }
    }

    public static class Close {
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.This Object frame, @Advice.Thrown Throwable failure) {
            OutboundPublicationProbe.closed(frame, failure);
        }
    }

    public static class Attempt {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static OutboundPublicationProbe.Attempt enter(@Advice.Argument(1) Object frame) {
            return OutboundPublicationProbe.attempt(frame);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter OutboundPublicationProbe.Attempt attempt,
                @Advice.Return long position, @Advice.Thrown Throwable failure) {
            OutboundPublicationProbe.attempted(attempt, position, failure);
        }
    }

    public static class Encoding {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static OutboundPublicationProbe.Sample enter() {
            return OutboundPublicationProbe.encoding();
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter OutboundPublicationProbe.Sample sample,
                @Advice.Thrown Throwable failure) {
            OutboundPublicationProbe.finish(sample, failure);
        }
    }

    public static class Offer {
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Return long position, @Advice.Thrown Throwable failure) {
            if (failure == null && position > 0) {
                OutboundPublicationProbe.point("OFFER_ACCEPTED");
            }
        }
    }

    public static class Commit {
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Thrown Throwable failure) {
            if (failure == null) {
                OutboundPublicationProbe.point("CLAIM_COMMIT");
            }
        }
    }

    public static class Abort {
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Thrown Throwable failure) {
            if (failure == null) {
                OutboundPublicationProbe.point("CLAIM_ABORT");
            }
        }
    }
}
