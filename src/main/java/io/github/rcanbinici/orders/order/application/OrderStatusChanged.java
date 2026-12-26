package io.github.rcanbinici.orders.order.application;

import java.time.Instant;

record OrderStatusChanged(String previousStatus, String newStatus, Instant changedAt) implements OrderEvent.Data {

	static final String EVENT_TYPE = "OrderStatusChanged";

}
