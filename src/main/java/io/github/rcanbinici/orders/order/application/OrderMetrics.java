package io.github.rcanbinici.orders.order.application;

import java.util.EnumMap;
import java.util.Map;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Counts what happens to orders. The counters exist from the start: Prometheus sees an increase only between two values
 * of a counter, so it would miss the first event of a counter that appears together with it.
 */
@Component
class OrderMetrics {

	private final Counter placed;

	private final Counter replays;

	private final Counter keyReuses;

	private final Map<OrderStatus, Counter> statusChanges = new EnumMap<>(OrderStatus.class);

	OrderMetrics(MeterRegistry registry) {
		// Not "orders.created": Prometheus reserves the suffix "_created", so the name would become orders_total.
		placed = Counter.builder("orders.placed").description("Orders created through the API").register(registry);
		replays = Counter.builder("orders.idempotency.replays")
			.description("Create requests that were answered with the order of an earlier request with the same key")
			.register(registry);
		keyReuses = Counter.builder("orders.idempotency.key.reuses")
			.description("Create requests that were rejected because their key belongs to a different request")
			.register(registry);
		for (OrderStatus status : OrderStatus.values()) {
			if (status != OrderStatus.CREATED) { // no order can change to it
				statusChanges.put(status,
						Counter.builder("orders.status.changes")
							.description("Status changes of orders by their new status")
							.tag("status", status.getValue())
							.register(registry));
			}
		}
	}

	void placed() {
		incrementAfterCommit(placed);
	}

	void replayed() {
		incrementAfterCommit(replays);
	}

	void statusChanged(OrderStatus newStatus) {
		incrementAfterCommit(statusChanges.get(newStatus));
	}

	/** Counted at once, because the exception that follows rolls the transaction back. */
	void keyReused() {
		keyReuses.increment();
	}

	/** What is rolled back did not happen, so it must not be counted. */
	private static void incrementAfterCommit(Counter counter) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			counter.increment();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				counter.increment();
			}
		});
	}

}
