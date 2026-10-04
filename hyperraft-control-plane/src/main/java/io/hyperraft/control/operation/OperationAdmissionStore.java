package io.hyperraft.control.operation;

import java.util.List;

/**
 * Durable admission and idempotency boundary for one Control process.
 *
 * <p>The adapter atomically replaces a bounded receipt image before HTTP
 * reports acceptance. Runtime status is intentionally not persisted; recovered
 * receipts become INDETERMINATE until actual state is inspected.
 */
public interface OperationAdmissionStore {
    List<StoredAdmission> load();

    void save(List<StoredAdmission> admissions);
}
