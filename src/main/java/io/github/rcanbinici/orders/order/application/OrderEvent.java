package io.github.rcanbinici.orders.order.application;

import java.time.Instant;
import java.util.UUID;

/**
 * An event as other services see it. The JSON Schemas in resources/events describe it: a change that existing consumers
 * could not read needs a new schema version. It does not use {@link OrderDetail}, so the API can change on its own.
 *
 * @param eventId lets consumers recognise an event they have already processed
 * @param orderVersion the version of the order after this change, 0 for a new order
 */
record OrderEvent(UUID eventId, String eventType, int schemaVersion, Instant occurredAt, String orderId,
		long orderVersion, Data data) {

	static final int SCHEMA_VERSION = 1;

	/** What happened. */
	sealed interface Data permits OrderCreated, OrderStatusChanged {
	}

}
