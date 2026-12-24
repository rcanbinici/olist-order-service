package io.github.rcanbinici.orders.order.application;

import io.github.rcanbinici.orders.order.domain.OrderStatus;

/** Thrown when the order lifecycle allows a status change, but not for this caller. */
public class StatusChangeNotPermittedException extends RuntimeException {

	private final OrderStatus currentStatus;

	private final OrderStatus requestedStatus;

	public StatusChangeNotPermittedException(OrderStatus currentStatus, OrderStatus requestedStatus) {
		super("The caller may not change this order from '%s' to '%s'".formatted(currentStatus.getValue(),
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

}
