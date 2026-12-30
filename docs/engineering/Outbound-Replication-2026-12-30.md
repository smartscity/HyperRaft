# Outbound replication experiment

## Decision before implementation

Base 12454d44. On the previous instrumented second window, 301 adjacent offers
within 250 µs included 242 pairs already sharing storage. On the receive side
only two of 713 additional checks found a complete message. The 1,703 B
32-entry envelope needs two fragments at 1,376 B usable. Saving 16 B per
entry less one 8 B term predicts 1,199 B. A 9.47 µs per transfer wall
gap needs an actual change in critical-path work. Counts alone cannot establish it.

* Factor 1. The dispatcher can reserve both existing credits when the session
  authorizes an immediate continuation or hot refill. One optional internal
  transport interface takes two detached envelopes through one admission
  section and one signal. Each has its own capacity charge, deadline, native
  offer and local future. One free slot admits only the head. Retries, cold
  reads, heartbeats, snapshots, suppressed continuations and an unavailable
  extension use singles. No holding the head to acquire a future tail.
* Factor 2. DESIGN_CHANGE_REQUIRED for shipping a new inner body. Isolated
  opt-in evaluation only. Peer envelope v1 and ordinary v2/v3 decode remain
  unchanged. Use a separate, non-voting capability exchange (replication
  request ID zero, reserved discriminator outside v2/v3, exact length,
  challenge echo, term and peer binding, one state per configured endpoint).
  Old dispatchers reject these before consensus. A probe is never a heartbeat,
  a reply never a replication result. No response means v3. Invalidate on
  retry or lifetime reset, never wait for negotiation. Disable sending before
  rollback. A downgraded peer ignoring a stale compact request must get the
  original logical RPC on timeout in v3. No extension of deadlines.
* A negotiated v4 data run retains the complete header, shares one term,
  derives checked consecutive indices and preserves kinds, lengths and
  bytes. Keep legacy eligibility limits and use v3 on mixed runs. Retain
  original independent ACK matching, same-term durable quorum including
  local publication, persisted commit, ordered Apply, deduplication,
  read barriers and crash recovery. No WAL, MTU, group resource, scheduling
  priority, thread or client changes.

Run impacted contract, lifecycle and failure checks then instrument each
factor alone and together. Count real inbound fragments, full envelopes,
handoffs, native retries and queue pressure. Test isolated send failures.
Keep probes out of scoring. Use a rotating three-block Linux comparison
including unchanged control and JRaft. Reject on safety failures, inconsistent
lead or cost greater than benefit. Roll back the exact diff, retaining
evidence. No release or main change.

[Replica owner](../05-Code-Level-Design/08-Runtime/02-Replica.md) ·
[Progress](../05-Code-Level-Design/04-Replication/03-Progress-Conflict-Catchup.md) ·
[Transport](../05-Code-Level-Design/06-Transport/01-SPI.md) ·
[Aeron](../05-Code-Level-Design/07-Transport-Aeron/01-Aeron-Types.md)

## Implementation and architecture review

The implementation is an isolated, default-off experiment. Use the same
base options as the measured driver. The two additional switches are
`hyperraft.experimental.sendPair` and `hyperraft.experimental.compactRun`.
Neither changes the configured two-request or byte limit. Both are
process-start options. Changing system properties while running is unsupported.

* The dispatcher owns the existing replication window. It reserves the
  second ID only if normal continuation or refill rules allow it now.
  A deferred continuation has no extra queue. The transport adapter
  publishes two outbound entries before one signal under the monitor
  used by pendingOffers. No composite packet, extra data slot, joint
  completion, lock across a native offer or second retry loop.
* PairedOffer is an optional internal provider extension. A provider can
  support ReplicationNegotiation independently. No method was added to
  PeerTransport. No dependency from Runtime to Aeron. Existing adapters
  that parse every replication as data are excluded from negotiation.
  Two initial failures demonstrated why this local provider declaration
  matters. It does not establish remote support.
* ReplicationVersions owns only a dispatcher-local choice per configured
  destination. The group and source are routed and checked before a
  response can match the term and random challenge. It is a capability
  check under the existing trust model and supplies no authentication.
  Queries and echoes use ID zero, which regular sequence allocation
  skips. Normal v2/v3 data at ID zero can still be decoded. The normal
  admission happens **before** the optional query to avoid claiming the
  only available credit ahead of real work. A lost exchange leaves
  subsequent sends on the old format. A retry invalidates the choice.
  There is no per-request timer, native buffer lease or pending future
  for capability agreement. Malformed control messages never reach
  election or log handlers.
* RaftPeerCodec limits size using the expanded representation first.
  Compact encoding uses the existing direct copy mechanism and preserves
  detached immutable envelopes. This is a measurement of the whole
  encoder choice including that copy path. It cannot isolate byte count
  from allocation effects. Only same-term DATA runs use the new inner
  version. An older binary explicitly rejects v4. Rollback disables
  sending, drains the transport and restarts on the original installation.
  The old encoder reconstructs its ordinary v3 representation from the
  original immutable data request. No governance payload, protocol result,
  ticket, membership record or WAL record is translated.

The change uses the existing Adapter and an optional capability interface.
A general-purpose batch executor would introduce a second scheduler,
capacity and failure boundary. There are no added worker threads or
per-group staging buffers. The extra state is O(configured peers).
Default wire emission remains unchanged. Explicit review of compatibility
is still required for any release of this experiment. Neither a rolling
binary downgrade under traffic nor a three-host durability equivalence
test has been performed.

[English report](../benchmark/analysis/2026-12-30-media-continuity/final-report.en.md) · [中文报告](../benchmark/analysis/2026-12-30-media-continuity/final-report.zh-CN.md)
