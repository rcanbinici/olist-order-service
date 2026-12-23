package io.github.rcanbinici.orders.order.domain;

import java.util.Set;

/** Thrown when the order lifecycle does not allow a status change. */
public class IllegalStatusTransitionException extends RuntimeException {

	private final OrderStatus currentStatus;

	private final OrderStatus requestedStatus;

	public IllegalStatusTransitionException(OrderStatus currentStatus, OrderStatus requestedStatus) {
		super("An order in status '%s' cannot change to '%s'".formatted(currentStatus.getValue(),
				requestedStatus.getValue()));
		this.currentStatus = currentStatus;
		this.requestedStatus = requestedStatus;
	}

	public OrderStatus getCurrentStatus() {
		return currentStatus;
	}

	public OrderStatus getRequestedStatus() {
		return requestedStatus;
	}

	public Set<OrderStatus> getAllowedStatuses() {
		return currentStatus.allowedNext();
	}

}
