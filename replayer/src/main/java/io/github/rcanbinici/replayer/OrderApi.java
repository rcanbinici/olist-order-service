package io.github.rcanbinici.replayer;

import java.util.List;

/** What the replay needs from the order service. Every method throws a ReplayException if the replay cannot go on. */
interface OrderApi {

	/** Safe to repeat with the same key and request. */
	Creation create(String idempotencyKey, NewOrder order) throws InterruptedException;

	/** Moves the order to its next status. Safe to repeat. */
	void changeStatus(String orderId, OrderStatus status) throws InterruptedException;

	/** The body of a create request. */
	record NewOrder(String customerId, List<OlistOrder.Line> lines, List<OlistOrder.Payment> payments) {

		static NewOrder copyOf(OlistOrder order) {
			return new NewOrder(order.customerId(), order.lines(), order.payments());
		}

	}

	sealed interface Creation {
	}

	/**
	 * @param repeated true if an earlier request with the same key had already created the order
	 */
	record Created(String orderId, boolean repeated) implements Creation {
	}

	/** The service does not accept this order, however often it is sent. */
	record Rejected(String reason) implements Creation {
	}

}
