package io.hyperraft.benchmark.account;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable AVL receipt index; each insertion copies only a balanced search path.
 *
 * <p>Nodes never escape and old State roots remain valid. Iteration is sorted by
 * request id and owns a logarithmically bounded traversal stack. No deletion or
 * mutation view is exposed; complete receipt history retains the account bound.
 */
final class ReceiptHistory extends AbstractMap<Long, AccountModel.Fact> {
    private final Node root;

    private ReceiptHistory(Node root) {
        this.root = root;
    }

    static ReceiptHistory copyOf(Map<Long, AccountModel.Fact> source) {
        if (source instanceof ReceiptHistory history) {
            return history;
        }
        ReceiptHistory result = new ReceiptHistory(null);
        for (var entry : source.entrySet()) {
            if (entry.getKey() != entry.getValue().request().id()) {
                throw new IllegalArgumentException("receipt key mismatch");
            }
            result = result.add(entry.getValue());
        }
        return result;
    }

    ReceiptHistory add(AccountModel.Fact fact) {
        Objects.requireNonNull(fact, "fact");
        if (size() >= AccountModel.MAX_RECEIPTS) {
            throw new IllegalStateException("receipt history capacity");
        }
        return new ReceiptHistory(insert(root, fact));
    }

    @Override
    public AccountModel.Fact get(Object key) {
        if (!(key instanceof Long id)) {
            return null;
        }
        Node node = root;
        while (node != null) {
            int order = Long.compare(id, node.fact().request().id());
            if (order == 0) {
                return node.fact();
            }
            node = order < 0 ? node.left() : node.right();
        }
        return null;
    }

    @Override
    public int size() {
        return count(root);
    }

    @Override
    public Set<Entry<Long, AccountModel.Fact>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public int size() {
                return ReceiptHistory.this.size();
            }

            @Override
            public Iterator<Entry<Long, AccountModel.Fact>> iterator() {
                return new Iterator<>() {
                    private final ArrayDeque<Node> path = new ArrayDeque<>();
                    {
                        descend(root);
                    }

                    private void descend(Node node) {
                        while (node != null) {
                            path.push(node);
                            node = node.left();
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        return !path.isEmpty();
                    }

                    @Override
                    public Entry<Long, AccountModel.Fact> next() {
                        if (path.isEmpty()) {
                            throw new NoSuchElementException();
                        }
                        Node node = path.pop();
                        descend(node.right());
                        return Map.entry(node.fact().request().id(), node.fact());
                    }
                };
            }
        };
    }

    private static Node insert(Node node, AccountModel.Fact fact) {
        if (node == null) {
            return node(fact, null, null);
        }
        int order = Long.compare(fact.request().id(), node.fact().request().id());
        if (order == 0) {
            throw new IllegalStateException("duplicate fact in result batch");
        }
        Node updated = order < 0
                ? node(node.fact(), insert(node.left(), fact), node.right())
                : node(node.fact(), node.left(), insert(node.right(), fact));
        int balance = height(updated.left()) - height(updated.right());
        if (balance > 1) {
            if (height(updated.left().left()) < height(updated.left().right())) {
                updated = node(updated.fact(), rotateLeft(updated.left()), updated.right());
            }
            return rotateRight(updated);
        }
        if (balance < -1) {
            if (height(updated.right().right()) < height(updated.right().left())) {
                updated = node(updated.fact(), updated.left(), rotateRight(updated.right()));
            }
            return rotateLeft(updated);
        }
        return updated;
    }

    private static Node rotateLeft(Node node) {
        Node right = node.right();
        return node(right.fact(), node(node.fact(), node.left(), right.left()), right.right());
    }

    private static Node rotateRight(Node node) {
        Node left = node.left();
        return node(left.fact(), left.left(), node(node.fact(), left.right(), node.right()));
    }

    private static Node node(AccountModel.Fact fact, Node left, Node right) {
        return new Node(fact, left, right, 1 + Math.max(height(left), height(right)),
                1 + count(left) + count(right));
    }

    private static int height(Node node) {
        return node == null ? 0 : node.height();
    }

    private static int count(Node node) {
        return node == null ? 0 : node.count();
    }

    private record Node(AccountModel.Fact fact, Node left, Node right, int height, int count) {}
}
