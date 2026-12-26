package io.github.rcanbinici.orders.order.application;

import java.time.Instant;
import java.util.UUID;

/** Stores events in the database until they are published. */
public interface Outbox {

	/** Call only inside the transaction of the change, so that both are committed or neither. */
	void append(UUID eventId, String aggregateId, String eventType, String payload, Instant createdAt);

}
