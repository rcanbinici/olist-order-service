package io.github.rcanbinici.orders.order.application;

import java.time.Instant;
import java.util.UUID;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns changes of an order into events and puts them into the outbox. Call it after the change is flushed: only then
 * does the order have its new version.
 */
@Component
class OrderEvents {

	// Not the mapper of the API, so that settings for the API cannot change the events.
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final Outbox outbox;

	OrderEvents(Outbox outbox) {
		this.outbox = outbox;
	}

	void created(Order order) {
		append(order, OrderCreated.EVENT_TYPE, order.getPurchasedAt(), OrderCreated.from(order));
	}

	void statusChanged(Order order, OrderStatus previousStatus, Instant changedAt) {
		append(order, OrderStatusChanged.EVENT_TYPE, changedAt,
				new OrderStatusChanged(previousStatus.getValue(), order.getStatus().getValue(), changedAt));
	}

	private void append(Order order, String eventType, Instant occurredAt, OrderEvent.Data data) {
		OrderEvent event = new OrderEvent(UUID.randomUUID(), eventType, OrderEvent.SCHEMA_VERSION, occurredAt,
				order.getId(), order.getVersion(), data);
		outbox.append(event.eventId(), event.orderId(), eventType, JSON.writeValueAsString(event), occurredAt);
	}

}
