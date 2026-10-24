package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;
import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Bounded versioned wire codec for one-node control requests and responses.
 *
 * <p>This transport schema is separate from the Raft configuration log's
 * durable format. It validates all lengths and exact frame consumption before
 * any Server administration handler sees decoded data.
 */
public final class AdminRpcCodec {
    public static final byte VERSION = 7;
    private static final int MAX_FRAME_BYTES = 64 * 1024;
    private static final int MAX_MEMBERS = 256;

    private AdminRpcCodec() {}

    /**
     * Recognizes every supported Admin envelope before multiplexed RPC decoding.
     */
    public static boolean supportsVersion(byte version) {
        return version == 5 || version == 6 || version == VERSION;
    }

    public static byte[] encodeRequest(AdminRequest request) {
        ByteBuffer out = ByteBuffer.allocate(MAX_FRAME_BYTES);
        try {
            byte version = request.command() instanceof AdminGovernanceCommand ? VERSION
                    : request.command() instanceof AdminCommand.Capabilities
                    || request.command() instanceof AdminCommand.ObserveReplicaState
                    || request.command() instanceof AdminTransferCommand ? (byte) 6 : 5;
            out.put(version).putLong(request.requestId());
            putText(out, request.clusterId().value());
            putText(out, request.groupId().value());
            putText(out, request.replyEndpoint().host());
            out.putInt(request.replyEndpoint().port());
            putCommand(out, request.command());
            return exact(out);
        } catch (BufferOverflowException failure) {
            throw new IllegalArgumentException("Admin request exceeds frame bound", failure);
        }
    }

    public static AdminRequest decodeRequest(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            int version = version(in);
            long id = in.getLong();
            ClusterId cluster = new ClusterId(ProtocolText.read(in));
            GroupId group = new GroupId(ProtocolText.read(in));
            Endpoint reply = new Endpoint(ProtocolText.read(in), in.getInt());
            AdminCommand command = readCommand(in, version, cluster, group);
            BinaryReader.requireEnd(in);
            return new AdminRequest(id, cluster, group, reply, command);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Admin request", failure);
        }
    }

    public static byte[] encodeResponse(AdminResponse response) {
        ByteBuffer out = ByteBuffer.allocate(MAX_FRAME_BYTES);
        try {
            out.put(response.payload() instanceof AdminGovernancePayload ? VERSION
                    : response.reason() != null ? response.reason().wireVersion()
                    : response.payload() == null ? (byte) 5 : (byte) 6)
                    .put((byte) response.status().code())
                    .putLong(response.requestId());
            putNullableNode(out, response.leaderHint());
            if (response.nodeView() != null) {
                out.put((byte) 1);
                putView(out, response.nodeView());
            } else if (response.removal() != null) {
                out.put((byte) 2);
                putRemoval(out, response.removal());
            } else if (response.snapshotView() != null) {
                out.put((byte) 3);
                putSnapshot(out, response.snapshotView());
            } else if (response.payload() instanceof AdminGovernancePayload governance) {
                AdminGovernanceCodec.writeResult(out, governance);
            } else if (response.payload() instanceof AdminTransferPayload transfer) {
                AdminTransferCodec.writeResult(out, transfer);
            } else if (response.payload() != null) {
                out.put(response.payload() instanceof AdminCapabilities ? (byte) 4 : (byte) 5);
                AdminObservationCodec.write(out, response.payload());
            } else {
                out.put((byte) 0);
            }
            if (response.reason() != null) {
                out.put((byte) 1);
                putText(out, response.reason().name());
            }
            return exact(out);
        } catch (BufferOverflowException failure) {
            throw new IllegalArgumentException("Admin response exceeds frame bound", failure);
        }
    }

    public static AdminResponse decodeResponse(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            int version = version(in);
            AdminStatus status = AdminStatus.fromCode(Byte.toUnsignedInt(in.get()));
            long id = in.getLong();
            NodeId hint = readNullableNode(in);
            int kind = Byte.toUnsignedInt(in.get());
            if (version < 6 && kind > 3) {
                throw new IllegalArgumentException("result requires Admin v6");
            }
            if (version < 7 && kind > 9) {
                throw new IllegalArgumentException("result requires Admin v7");
            }
            AdminResponse response = switch (kind) {
                case 0 -> new AdminResponse(id, status, hint, null, null, null);
                case 1 -> new AdminResponse(id, status, hint, readView(in), null, null);
                case 2 -> new AdminResponse(id, status, hint, null, readRemoval(in), null);
                case 3 -> new AdminResponse(id, status, hint, null, null, readSnapshot(in));
                case 4 -> new AdminResponse(id, status, hint, null, null, null,
                        AdminObservationCodec.read(in, AdminCapabilities.class));
                case 5 -> new AdminResponse(id, status, hint, null, null, null,
                        AdminObservationCodec.read(in, AdminReplicaState.class));
                case 6, 7, 8, 9 -> new AdminResponse(id, status, hint, null, null, null,
                        AdminTransferCodec.readResult(in, kind));
                case 10, 11, 12, 13 -> new AdminResponse(id, status, hint, null, null, null,
                        AdminGovernanceCodec.readResult(in, kind));
                default -> throw new IllegalArgumentException("Admin result type");
            };
            if (version >= 6 && kind == 0 && status != AdminStatus.SUCCESS && in.hasRemaining()) {
                if (in.get() != 1) {
                    throw new IllegalArgumentException("unsupported Admin rejection schema");
                }
                response = new AdminResponse(id, status, hint, null, null, null, null,
                        AdminReason.valueOf(ProtocolText.read(in)));
            }
            BinaryReader.requireEnd(in);
            return response;
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Admin response", failure);
        }
    }

    private static void putCommand(ByteBuffer out, AdminCommand command) {
        if (command instanceof AdminGovernanceCommand governance) {
            AdminGovernanceCodec.write(out, governance);
        } else if (command instanceof AdminTransferCommand transfer) {
            AdminTransferCodec.write(out, transfer);
        } else if (command instanceof AdminCommand.Observe) {
            out.put((byte) 1);
        } else if (command instanceof AdminCommand.EnsureReplica ensure) {
            out.put((byte) 2);
            putConfig(out, ensure.seed());
        } else if (command instanceof AdminCommand.DestroyReplica destroy) {
            out.put((byte) 3);
            putRemoval(out, destroy.removal());
        } else if (command instanceof AdminCommand.ChangeMembership change) {
            out.put((byte) 4).put(actionCode(change.action()));
            putText(out, change.target().value());
            putNullableNode(out, change.source());
            putBoolean(out, change.retainSourceAsLearner());
        } else if (command instanceof AdminCommand.TransferLeadership transfer) {
            out.put((byte) 5);
            putText(out, transfer.target().value());
        } else if (command instanceof AdminCommand.ConfirmRemoval confirm) {
            out.put((byte) 6);
            putText(out, confirm.removedNode().value());
            out.putLong(confirm.timeoutNanos());
        } else if (command instanceof AdminCommand.CaptureSnapshot) {
            out.put((byte) 7);
        } else if (command instanceof AdminCommand.ObserveSnapshot) {
            out.put((byte) 8);
        } else if (command instanceof AdminCommand.Capabilities) {
            out.put((byte) 9);
        } else if (command instanceof AdminCommand.ObserveReplicaState state) {
            out.put((byte) 10);
            putNullableNode(out, state.target());
        } else {
            throw new IllegalArgumentException("unknown Admin command");
        }
    }

    private static AdminCommand readCommand(ByteBuffer in, int version, ClusterId cluster, GroupId group) {
        int kind = Byte.toUnsignedInt(in.get());
        if (version < 6 && kind > 8) {
            throw new IllegalArgumentException("command requires Admin v6");
        }
        if (version < 7 && kind > 19) {
            throw new IllegalArgumentException("command requires Admin v7");
        }
        return switch (kind) {
            case 1 -> new AdminCommand.Observe();
            case 2 -> new AdminCommand.EnsureReplica(readConfig(in));
            case 3 -> new AdminCommand.DestroyReplica(readRemoval(in));
            case 4 -> new AdminCommand.ChangeMembership(
                    readAction(in.get()), new NodeId(ProtocolText.read(in)),
                    readNullableNode(in), readBoolean(in));
            case 5 -> new AdminCommand.TransferLeadership(new NodeId(ProtocolText.read(in)));
            case 6 -> new AdminCommand.ConfirmRemoval(new NodeId(ProtocolText.read(in)),
                    in.getLong());
            case 7 -> new AdminCommand.CaptureSnapshot();
            case 8 -> new AdminCommand.ObserveSnapshot();
            case 9 -> new AdminCommand.Capabilities();
            case 10 -> new AdminCommand.ObserveReplicaState(readNullableNode(in));
            case 11, 12, 13, 14, 15, 16, 17, 18, 19 -> AdminTransferCodec.read(in, kind);
            case 20, 21, 22, 23, 24 -> AdminGovernanceCodec.read(in, kind, cluster, group);
            default -> throw new IllegalArgumentException("unknown Admin command type");
        };
    }

    static byte actionCode(AdminCommand.ChangeMembership.Action action) {
        return switch (action) {
            case ADD_LEARNER -> 1;
            case REMOVE_LEARNER -> 2;
            case PROMOTE_LEARNER -> 3;
            case ADD_VOTER -> 4;
            case REMOVE_VOTER -> 5;
            case REPLACE_VOTER -> 6;
        };
    }

    static AdminCommand.ChangeMembership.Action readAction(byte code) {
        return switch (Byte.toUnsignedInt(code)) {
            case 1 -> AdminCommand.ChangeMembership.Action.ADD_LEARNER;
            case 2 -> AdminCommand.ChangeMembership.Action.REMOVE_LEARNER;
            case 3 -> AdminCommand.ChangeMembership.Action.PROMOTE_LEARNER;
            case 4 -> AdminCommand.ChangeMembership.Action.ADD_VOTER;
            case 5 -> AdminCommand.ChangeMembership.Action.REMOVE_VOTER;
            case 6 -> AdminCommand.ChangeMembership.Action.REPLACE_VOTER;
            default -> throw new IllegalArgumentException("Admin Membership action");
        };
    }

    private static void putView(ByteBuffer out, AdminNodeView view) {
        putText(out, view.nodeId().value());
        putBoolean(out, view.hosted());
        if (!view.hosted()) {
            return;
        }
        putBoolean(out, view.running());
        putMembership(out, view.membership());
        putBoolean(out, view.leader());
        putNullableNode(out, view.leaderHint());
        out.putLong(view.term()).putLong(view.commitIndex())
                .putLong(view.appliedIndex());
        putBoolean(out, view.membershipChangeInProgress());
        if (view.matchIndices().size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Admin progress peers");
        }
        out.putShort((short) view.matchIndices().size());
        view.matchIndices().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(
                        java.util.Comparator.comparing(NodeId::value)))
                .forEach(entry -> {
                    putText(out, entry.getKey().value());
                    out.putLong(entry.getValue());
                });
    }

    private static AdminNodeView readView(ByteBuffer in) {
        NodeId node = new NodeId(ProtocolText.read(in));
        if (!readBoolean(in)) {
            return AdminNodeView.unhosted(node);
        }
        boolean running = readBoolean(in);
        GroupMembership membership = readMembership(in);
        boolean leader = readBoolean(in);
        NodeId hint = readNullableNode(in);
        long term = in.getLong();
        long commit = in.getLong();
        long applied = in.getLong();
        boolean changing = readBoolean(in);
        int count = Short.toUnsignedInt(in.getShort());
        if (count > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Admin progress peers");
        }
        Map<NodeId, Long> progress = new HashMap<>();
        for (int index = 0; index < count; index++) {
            if (progress.put(new NodeId(ProtocolText.read(in)), in.getLong()) != null) {
                throw new IllegalArgumentException("duplicate Admin progress peer");
            }
        }
        return new AdminNodeView(node, true, running, membership, leader, hint,
                term, commit, applied, changing, progress);
    }

    static void putRemoval(ByteBuffer out, CommittedRemoval removal) {
        putText(out, removal.groupId().value());
        putText(out, removal.removedNode().value());
        putMembership(out, removal.membership());
        out.putLong(removal.readIndex());
        putText(out, removal.leader().value());
        out.putLong(removal.leaderTerm());
    }

    static CommittedRemoval readRemoval(ByteBuffer in) {
        return new CommittedRemoval(new GroupId(ProtocolText.read(in)),
                new NodeId(ProtocolText.read(in)), readMembership(in),
                in.getLong(), new NodeId(ProtocolText.read(in)), in.getLong());
    }

    private static void putSnapshot(ByteBuffer out, AdminSnapshotView snapshot) {
        putBoolean(out, snapshot.present());
        out.putLong(snapshot.lastIncludedIndex()).putLong(snapshot.lastIncludedTerm())
                .putLong(snapshot.payloadBytes());
    }

    private static AdminSnapshotView readSnapshot(ByteBuffer in) {
        return new AdminSnapshotView(readBoolean(in), in.getLong(), in.getLong(),
                in.getLong());
    }

    private static void putMembership(ByteBuffer out, GroupMembership membership) {
        out.putLong(membership.configurationLogIndex());
        MembershipConfiguration configuration = membership.configuration();
        if (configuration instanceof StableMembership stable) {
            out.put((byte) 1);
            putConfig(out, stable.members());
        } else if (configuration instanceof JointMembership joint) {
            out.put((byte) 2);
            putConfig(out, joint.previous());
            putConfig(out, joint.next());
        } else {
            throw new IllegalArgumentException("unknown Membership configuration");
        }
    }

    private static GroupMembership readMembership(ByteBuffer in) {
        long index = in.getLong();
        MembershipConfiguration configuration = switch (Byte.toUnsignedInt(in.get())) {
            case 1 -> new StableMembership(readConfig(in));
            case 2 -> new JointMembership(readConfig(in), readConfig(in));
            default -> throw new IllegalArgumentException("Admin Membership form");
        };
        return new GroupMembership(configuration, index);
    }

    static void putConfig(ByteBuffer out, GroupMembershipConfig config) {
        putNodes(out, config.voters());
        putNodes(out, config.learners());
    }

    static GroupMembershipConfig readConfig(ByteBuffer in) {
        return new GroupMembershipConfig(readNodes(in), readNodes(in));
    }

    private static void putNodes(ByteBuffer out, Set<NodeId> nodes) {
        if (nodes.size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Admin Membership Nodes");
        }
        out.putShort((short) nodes.size());
        nodes.stream().map(NodeId::value).sorted().forEach(id -> putText(out, id));
    }

    private static Set<NodeId> readNodes(ByteBuffer in) {
        int count = Short.toUnsignedInt(in.getShort());
        if (count > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Admin Membership Nodes");
        }
        Set<NodeId> nodes = new HashSet<>();
        for (int index = 0; index < count; index++) {
            if (!nodes.add(new NodeId(ProtocolText.read(in)))) {
                throw new IllegalArgumentException("duplicate Admin Membership Node");
            }
        }
        return Set.copyOf(nodes);
    }

    private static void putText(ByteBuffer out, String value) {
        BinaryWriter.putBytes(out, ProtocolText.encode(value));
    }

    private static void putNullableNode(ByteBuffer out, NodeId node) {
        BinaryWriter.putBytes(out, BinaryWriter.utf8(
                node == null ? "" : node.value(), 0, ProtocolText.MAX_BYTES));
    }

    private static NodeId readNullableNode(ByteBuffer in) {
        String id = ProtocolText.read(in);
        return id.isEmpty() ? null : new NodeId(id);
    }

    private static void putBoolean(ByteBuffer out, boolean value) {
        out.put((byte) (value ? 1 : 0));
    }

    private static boolean readBoolean(ByteBuffer in) {
        return BinaryReader.readBoolean(in);
    }

    private static ByteBuffer source(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Admin frame size");
        }
        return BinaryReader.wrap(encoded, MAX_FRAME_BYTES);
    }

    private static int version(ByteBuffer in) {
        int version = Byte.toUnsignedInt(in.get());
        if (!supportsVersion((byte) version)) {
            throw new IllegalArgumentException("Admin RPC version");
        }
        return version;
    }

    private static byte[] exact(ByteBuffer out) {
        byte[] result = new byte[out.position()];
        out.flip();
        out.get(result);
        return result;
    }
}
