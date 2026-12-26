package io.github.rcanbinici.orders.order.infra;

import java.util.UUID;

/** A stored event that is waiting to be published. */
record OutboxEvent(long id, UUID eventId, String aggregateId, String eventType, String payload) {
}
