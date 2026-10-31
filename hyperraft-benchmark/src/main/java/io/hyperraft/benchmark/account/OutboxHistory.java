package io.hyperraft.benchmark.account;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * Immutable append-only outbox, sharing untouched 32-way tree blocks.
 *
 * <p>Four levels address the bounded account history. An append copies at most
 * four arrays of 32 references; callers cannot obtain or mutate those arrays.
 * Indexed reads and inherited ordered iteration preserve the List contract.
 */
final class OutboxHistory extends AbstractList<AccountModel.Event> implements RandomAccess {
    private final Object[] root;
    private final int size;

    private OutboxHistory(Object[] root, int size) {
        this.root = root;
        this.size = size;
    }

    static OutboxHistory copyOf(List<AccountModel.Event> source) {
        if (source instanceof OutboxHistory history) {
            return history;
        }
        OutboxHistory result = new OutboxHistory(new Object[32], 0);
        for (var event : source) {
            result = result.addEvent(event);
        }
        return result;
    }

    OutboxHistory addEvent(AccountModel.Event event) {
        Objects.requireNonNull(event, "event");
        if (size >= AccountModel.MAX_RECEIPTS) {
            throw new IllegalStateException("outbox capacity");
        }
        return new OutboxHistory(append(root, 15, size, event), size + 1);
    }

    private static Object[] append(Object[] block, int shift, int index, AccountModel.Event event) {
        Object[] copy = block == null ? new Object[32] : block.clone();
        int slot = (index >>> shift) & 31;
        copy[slot] = shift == 0 ? event : append((Object[]) copy[slot], shift - 5, index, event);
        return copy;
    }

    @Override
    public AccountModel.Event get(int index) {
        Objects.checkIndex(index, size);
        Object[] block = root;
        for (int shift = 15; shift > 0; shift -= 5) {
            block = (Object[]) block[(index >>> shift) & 31];
        }
        return (AccountModel.Event) block[index & 31];
    }

    @Override
    public int size() {
        return size;
    }
}
