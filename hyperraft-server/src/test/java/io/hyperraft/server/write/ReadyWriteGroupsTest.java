package io.hyperraft.server.write;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.QueueSlot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadyWriteGroupsTest {
    @Test
    void coalescesSignalsAndAllowsAConsumedGroupToRequeueBehindItsPeer() {
        ReadyWriteGroups ready = new ReadyWriteGroups(2);
        GroupWrites first = group("first");
        GroupWrites second = group("second");
        ready.register(first);
        ready.register(second);
        assertTrue(ready.offer(first));
        assertFalse(ready.offer(first));
        assertTrue(ready.offer(second));
        assertSame(first, ready.poll());
        assertTrue(ready.offer(first));
        assertSame(second, ready.poll());
        assertSame(first, ready.poll());
        assertNull(ready.poll());
        assertTrue(ready.isEmpty());
    }

    @Test
    void withdrawalRemovesQueuedReferencesAndFencesLateSignals() {
        ReadyWriteGroups ready = new ReadyWriteGroups(1);
        GroupWrites previous = group("previous");
        GroupWrites replacement = group("replacement");
        ready.register(previous);
        ready.offer(previous);
        assertThrows(IllegalStateException.class, () -> ready.register(replacement));
        ready.unregister(previous);
        assertFalse(ready.offer(previous));
        ready.register(replacement);
        assertTrue(ready.offer(replacement));
        assertSame(replacement, ready.poll());
        assertNull(ready.poll());
    }

    private GroupWrites group(String id) {
        return new GroupWrites(new GroupId(id), null, null, 1, 1,
                QueueSlot.DISABLED, ClientObservation.disabled(), ignored -> {});
    }
}
