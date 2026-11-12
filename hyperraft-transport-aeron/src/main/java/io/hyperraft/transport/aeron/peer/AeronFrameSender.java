package io.hyperraft.transport.aeron.peer;

import io.aeron.Publication;
import io.aeron.logbuffer.BufferClaim;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Encodes small peer frames directly into Aeron claims and offers larger frames.
 *
 * <p>One outbound owner serializes this sender and its reusable claim. A positive
 * result means local publication only. Every acquired claim commits or aborts in
 * the same call; fragmented frames retain a pool lease across retryable results.
 */
final class AeronFrameSender {
    private final BufferClaim claim = new BufferClaim();
    private final ClaimAttempt claimAttempt;
    private final AeronPeerTransport.OfferAttempt offerAttempt;
    private final int claimLimit;

    AeronFrameSender() {
        this(Publication::tryClaim, Publication::offer, Integer.MAX_VALUE);
    }

    AeronFrameSender(AeronPeerTransport.OfferAttempt offerAttempt) {
        this(Publication::tryClaim, offerAttempt, 0);
    }

    AeronFrameSender(ClaimAttempt claimAttempt,
            AeronPeerTransport.OfferAttempt offerAttempt, int claimLimit) {
        this.claimAttempt = Objects.requireNonNull(claimAttempt, "claimAttempt");
        this.offerAttempt = Objects.requireNonNull(offerAttempt, "offerAttempt");
        this.claimLimit = claimLimit;
    }

    /**
     * Attempts one publication without spinning or changing the original deadline.
     */
    long trySend(Publication publication, Frame frame, DirectFramePool pool) {
        if (frame.length() <= Math.min(claimLimit, publication.maxPayloadLength())) {
            return claim(publication, frame.encoding);
        }
        return offer(publication, frame, pool);
    }

    private long claim(Publication publication, PeerProtocolCodec.Encoding encoding) {
        long position = claimAttempt.claim(publication, encoding.length(), claim);
        if (position <= 0) {
            return position;
        }
        boolean committed = false;
        try {
            ByteBuffer backing = claim.buffer().byteBuffer();
            if (backing == null) {
                throw new IllegalStateException("Aeron claim has no managed buffer view");
            }
            int offset = claim.buffer().wrapAdjustment() + claim.offset();
            ByteBuffer destination = backing.duplicate().clear();
            destination.limit(offset + encoding.length()).position(offset);
            encoding.writeTo(destination);
            claim.commit();
            committed = true;
            return position;
        } finally {
            if (!committed) {
                claim.abort();
            }
        }
    }

    private long offer(Publication publication, Frame frame, DirectFramePool pool) {
        if (frame.lease == null) {
            frame.lease = pool.acquire(frame.length());
            if (frame.lease == null) {
                return Publication.BACK_PRESSURED;
            }
            frame.lease.encode(frame.encoding);
        }
        return offerAttempt.offer(publication, frame.lease.bytes());
    }

    /**
     * Owns an immutable encoding and an optional retained fragmented-frame lease.
     */
    static final class Frame implements AutoCloseable {
        private final PeerProtocolCodec.Encoding encoding;
        private DirectFramePool.Lease lease;

        Frame(PeerProtocolCodec.Encoding encoding) {
            this.encoding = Objects.requireNonNull(encoding, "encoding");
        }

        int length() {
            return encoding.length();
        }

        @Override
        public void close() {
            if (lease != null) {
                DirectFramePool.Lease returned = lease;
                lease = null;
                returned.close();
            }
        }
    }

    @FunctionalInterface
    interface ClaimAttempt {
        long claim(Publication publication, int length, BufferClaim claim);
    }
}
