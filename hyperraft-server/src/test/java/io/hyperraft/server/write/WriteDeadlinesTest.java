package io.hyperraft.server.write;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteDeadlinesTest {
    @Test
    void arbitraryRemovalAndReschedulingPreserveTheNearestDeadline() {
        var deadlines = new WriteDeadlines<Object>(4);
        Object first = new Object();
        Object second = new Object();
        Object third = new Object();
        Object fourth = new Object();
        deadlines.schedule(first, 10);
        deadlines.schedule(second, 20);
        deadlines.schedule(third, 30);
        deadlines.schedule(fourth, 40);

        assertTrue(deadlines.remove(second));
        assertSame(first, deadlines.first());
        deadlines.schedule(fourth, 5);
        assertSame(fourth, deadlines.first());
        deadlines.schedule(fourth, 50);
        assertSame(first, deadlines.first());
        assertTrue(deadlines.remove(first));
        assertSame(third, deadlines.first());
        assertTrue(deadlines.remove(third));
        assertSame(fourth, deadlines.first());
        assertTrue(deadlines.remove(fourth));
        assertFalse(deadlines.remove(fourth));
        assertNull(deadlines.first());
        assertEquals(Long.MAX_VALUE, deadlines.nextDeadline());
        assertEquals(0, deadlines.size());
    }

    @Test
    void capacityIsReturnedOnRemovalAndIdentityIsNotValueEquality() {
        var deadlines = new WriteDeadlines<String>(2);
        String first = new String("same");
        String second = new String("same");
        String third = "third";
        deadlines.schedule(first, 10);
        deadlines.schedule(second, 20);
        assertEquals(2, deadlines.size());
        assertThrows(IllegalStateException.class, () -> deadlines.schedule(third, 30));
        assertTrue(deadlines.remove(first));
        deadlines.schedule(third, 5);
        assertSame(third, deadlines.first());
        assertTrue(deadlines.remove(third));
        assertSame(second, deadlines.first());
    }

    @Test
    void interleavedUpdatesAndNonRootRemovalKeepTheExactEarliestItem() {
        var deadlines = new WriteDeadlines<Object>(96);
        Object[] items = new Object[96];
        for (int index = 0; index < items.length; index++) {
            items[index] = new Object();
            deadlines.schedule(items[index], 1_000 - index);
        }
        for (int index = 0; index < items.length; index += 2) {
            assertTrue(deadlines.remove(items[index]));
        }
        for (int index = 1; index < items.length; index += 2) {
            deadlines.schedule(items[index], index);
        }
        for (int index = 1; index < items.length; index += 2) {
            assertSame(items[index], deadlines.first());
            assertEquals(index, deadlines.nextDeadline());
            assertTrue(deadlines.remove(items[index]));
        }
        assertEquals(0, deadlines.size());
    }
}
