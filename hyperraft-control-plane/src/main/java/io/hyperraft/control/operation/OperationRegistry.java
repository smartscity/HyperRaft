package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Owns bounded Control admission, idempotency, conflict leases, and history.
 *
 * <p>Every map is bounded by the configured history capacity. No operation
 * record is Raft truth. A terminal record can be evicted only after active
 * admission has released its resource leases.
 */
final class OperationRegistry {
    private final int maxActive;
    private final int maxHistory;
    private final OperationAdmissionStore store;
    private final Map<OperationId, ControlOperation> operations = new LinkedHashMap<>();
    private final Map<IdempotencyScope, Registered> idempotency = new HashMap<>();
    private final GovernanceReservations leases;
    private int active;
    private boolean closed;

    OperationRegistry(int maxActive, int maxHistory, OperationAdmissionStore store) {
        this(maxActive, maxHistory, store, new GovernanceReservations());
    }

    OperationRegistry(int maxActive, int maxHistory, OperationAdmissionStore store,
                      GovernanceReservations leases) {
        if (maxActive < 1 || maxHistory < maxActive) {
            throw new IllegalArgumentException("invalid operation bounds");
        }
        this.maxActive = maxActive;
        this.maxHistory = maxHistory;
        this.store = Objects.requireNonNull(store, "store");
        this.leases = Objects.requireNonNull(leases, "leases");
        List<StoredAdmission> recovered = store.load();
        if (recovered.size() > maxHistory) {
            throw new IllegalStateException("too many recovered Control operations");
        }
        for (StoredAdmission receipt : recovered) {
            ControlOperation operation = new ControlOperation(receipt.id(),
                    receipt.type(), receipt.resource(), receipt.principalId(),
                    receipt.submittedAt(), OperationStatus.INDETERMINATE);
            IdempotencyScope scope = new IdempotencyScope(receipt.principalId(),
                    receipt.type(), receipt.resource(), receipt.key());
            if (operations.putIfAbsent(receipt.id(), operation) != null
                    || idempotency.putIfAbsent(scope, new Registered(operation,
                            receipt.fingerprintHash(), Set.of(), receipt)) != null) {
                throw new IllegalStateException("duplicate recovered Control operation");
            }
        }
    }

    synchronized Admission admit(ControlPrincipal principal, OperationType type,
                                 ControlResource resource, Set<ControlResource> conflicts,
                                 String key, String fingerprint) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(conflicts, "conflicts");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fingerprint, "fingerprint");
        if (key.isBlank() || key.length() > 128 || fingerprint.isBlank()
                || fingerprint.length() > 4096) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        if (closed) {
            throw new ControlFailure(ControlFailure.Code.STOPPED);
        }
        String fingerprintHash = hash(fingerprint);
        IdempotencyScope identity = new IdempotencyScope(principal.principalId(),
                type, resource, key);
        Registered existing = idempotency.get(identity);
        if (existing != null) {
            if (!existing.fingerprint.equals(fingerprintHash)) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
            }
            return new Admission(existing.operation, false);
        }
        if (active >= maxActive) {
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
        Set<ControlResource> reserved = Set.copyOf(conflicts);
        if (reserved.isEmpty() || !reserved.contains(resource)) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        for (ControlResource conflict : reserved) {
            if (!resource.clusterId().equals(conflict.clusterId())) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
            if (leases.holder(conflict) != null) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
            }
        }
        evictTerminalIfFull();
        ControlOperation operation = new ControlOperation(OperationId.create(), type,
                resource, principal.principalId());
        leases.holdTransient(reserved, operation.view().id());
        operations.put(operation.view().id(), operation);
        StoredAdmission receipt = new StoredAdmission(operation.view().id(), type,
                resource, principal.principalId(), key, fingerprintHash,
                operation.view().submittedAt());
        idempotency.put(identity, new Registered(operation, fingerprintHash,
                reserved, receipt));
        active++;
        persist();
        return new Admission(operation, true);
    }

    synchronized void release(ControlOperation operation) {
        Registered registration = registration(operation);
        if (registration == null) {
            return;
        }
        if (closed) {
            return;
        }
        boolean released = false;
        for (ControlResource conflict : registration.conflicts) {
            released |= leases.releaseTransient(conflict, operation.view().id());
        }
        registration.conflicts.clear();
        if (released) {
            active--;
        }
    }

    synchronized void abort(ControlOperation operation) {
        release(operation);
        operations.remove(operation.view().id());
        idempotency.values().removeIf(registered -> registered.operation == operation);
        persist();
    }

    synchronized OperationView get(OperationId id) {
        ControlOperation operation = operations.get(id);
        if (operation == null) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return operation.view();
    }

    synchronized OperationView cancel(OperationId id) {
        ControlOperation operation = operations.get(id);
        if (operation == null) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        operation.cancel();
        return operation.view();
    }

    synchronized OperationHistory history(OperationId id) {
        ControlOperation operation = operations.get(id);
        if (operation == null) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return operation.history();
    }

    synchronized void reserve(ControlOperation operation, ControlResource resource) {
        Registered registration = registration(operation);
        if (closed || registration == null || operation.view().status().terminal()) {
            throw new ControlFailure(ControlFailure.Code.STOPPED);
        }
        if (!operation.view().resource().clusterId().equals(resource.clusterId())) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        OperationId holder = leases.holder(resource);
        if (holder != null) {
            throw new ControlFailure(holder.equals(operation.view().id())
                    ? ControlFailure.Code.INVALID_REQUEST
                    : ControlFailure.Code.OPERATION_CONFLICT);
        }
        leases.holdTransient(Set.of(resource), operation.view().id());
        registration.conflicts.add(resource);
    }

    synchronized void release(ControlOperation operation, ControlResource resource) {
        Registered registration = registration(operation);
        if (registration != null && registration.conflicts.remove(resource)) {
            leases.releaseTransient(resource, operation.view().id());
        }
    }

    synchronized List<OperationView> list(ControlResource scope, int offset, int limit) {
        return list(scope, null, null, offset, limit);
    }

    synchronized List<OperationView> list(ControlResource scope, OperationType type,
                                          OperationStatus status, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return operations.values().stream().map(ControlOperation::view)
                .filter(view -> matches(view, scope, type, status))
                .sorted(java.util.Comparator.comparing(OperationView::submittedAt)
                        .reversed())
                .skip(offset).limit(limit).toList();
    }

    synchronized long count(ControlResource scope, OperationType type,
                            OperationStatus status) {
        return operations.values().stream().map(ControlOperation::view)
                .filter(view -> matches(view, scope, type, status)).count();
    }

    private static boolean matches(OperationView view, ControlResource scope,
                                   OperationType type, OperationStatus status) {
        return view.resource().clusterId().equals(scope.clusterId())
                && (scope instanceof ControlResource.Cluster
                        || scope.equals(view.resource()))
                && (type == null || view.type() == type)
                && (status == null || view.status() == status);
    }

    synchronized void close() {
        closed = true;
        operations.values().forEach(operation -> {
            if (!operation.view().status().terminal()) {
                operation.fail(ControlFailure.Code.INDETERMINATE);
            }
        });
        idempotency.values().forEach(registered -> registered.conflicts.forEach(resource ->
                leases.releaseTransient(resource, registered.operation.view().id())));
        active = 0;
    }

    private void evictTerminalIfFull() {
        if (operations.size() < maxHistory) {
            return;
        }
        Iterator<Map.Entry<OperationId, ControlOperation>> entries =
                operations.entrySet().iterator();
        while (entries.hasNext()) {
            ControlOperation candidate = entries.next().getValue();
            if (candidate.view().status().terminal()
                    && candidate.view().status() != OperationStatus.INDETERMINATE
                    && registration(candidate).conflicts.stream()
                            .noneMatch(conflict -> leases.holder(conflict) != null)) {
                entries.remove();
                idempotency.values().removeIf(registered ->
                        registered.operation == candidate);
                return;
            }
        }
        throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
    }

    private Registered registration(ControlOperation operation) {
        for (Registered registered : idempotency.values()) {
            if (registered.operation == operation) {
                return registered;
            }
        }
        return null;
    }

    private void persist() {
        List<StoredAdmission> receipts = new ArrayList<>(operations.size());
        for (ControlOperation operation : operations.values()) {
            Registered registered = registration(operation);
            receipts.add(registered.receipt);
        }
        try {
            store.save(List.copyOf(receipts));
        } catch (RuntimeException failure) {
            closed = true;
            throw failure;
        }
    }

    private static String hash(String fingerprint) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(fingerprint.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException failure) {
            throw new AssertionError("SHA-256 unavailable", failure);
        }
    }

    record Admission(ControlOperation operation, boolean created) {}

    private record IdempotencyScope(String principalId, OperationType type,
                                    ControlResource resource, String key) {}

    private static final class Registered {
        private final ControlOperation operation;
        private final String fingerprint;
        private final Set<ControlResource> conflicts;
        private final StoredAdmission receipt;

        private Registered(ControlOperation operation, String fingerprint,
                           Set<ControlResource> conflicts, StoredAdmission receipt) {
            this.operation = operation;
            this.fingerprint = fingerprint;
            this.conflicts = new HashSet<>(conflicts);
            this.receipt = receipt;
        }
    }
}
