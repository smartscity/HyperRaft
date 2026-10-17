package io.hyperraft.observability.metric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeQueueObservationTest {
    @Test
    void clearingBeyondOneSlotsDepthCannotRemoveAnotherSlotsWork() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            NodeQueueObservation queues = NodeQueueObservation.bind(registry);
            QueueSlot first = queues.pendingAdmin(2);
            QueueSlot second = queues.pendingAdmin(2);
            first.admitted();
            second.admitted();
            first.cleared(10);
            first.drained();
            first.cleared(0);
            first.cleared(-1);
            first.close();
            first.close();
            first.admitted();
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"admin_pending\"} 1.0"));
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"admin_pending\"} 2.0"));
            second.close();
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"admin_pending\"} 0.0"));
        }
    }

    @Test
    void aggregatesAcrossGroupsAndRemovesCapacityOnClose() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            NodeQueueObservation queues = NodeQueueObservation.bind(registry);
            InboxObservation first = queues.inbox(2, 3, 1, 1);
            InboxObservation second = queues.inbox(2, 3, 1, 1);
            first.peers().admitted();
            second.peers().admitted();
            second.peers().rejected();
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"peer_ingress\"} 2.0"));
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"peer_ingress\"} 4.0"));
            first.close();
            second.peers().drained();
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"peer_ingress\"} 0.0"));
            assertTrue(registry.scrape().contains(
                    "hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"peer_ingress\"} 2.0"));
            second.close();
        }
    }

    @Test
    void readIngressTracksAdmissionPressureAndGroupRemoval() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            NodeQueueObservation queues = NodeQueueObservation.bind(registry);
            QueueSlot reads = queues.readIngress(2);
            reads.admitted();
            reads.rejected();
            String active = registry.scrape();
            assertTrue(active.contains("hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"read_pending\"} 1.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_high_watermark{cluster_id=\"c\",node_id=\"n\",queue=\"read_pending\"} 1.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_rejections_total{cluster_id=\"c\",node_id=\"n\",queue=\"read_pending\"} 1.0"));
            reads.close();
            assertTrue(registry.scrape().contains("hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"read_pending\"} 0.0"));
        }
    }

    @Test
    void pendingWriteSlotsAggregateAndReleaseCapacity() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            NodeQueueObservation queues = NodeQueueObservation.bind(registry);
            QueueSlot first = queues.pendingWrites(2);
            QueueSlot second = queues.pendingWrites(3);
            first.admitted();
            second.admitted();
            second.rejected();
            first.close();
            String active = registry.scrape();
            assertTrue(active.contains("hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"write_pending\"} 1.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"write_pending\"} 3.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_high_watermark{cluster_id=\"c\",node_id=\"n\",queue=\"write_pending\"} 2.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_rejections_total{cluster_id=\"c\",node_id=\"n\",queue=\"write_pending\"} 1.0"));
            second.close();
        }
    }
}
