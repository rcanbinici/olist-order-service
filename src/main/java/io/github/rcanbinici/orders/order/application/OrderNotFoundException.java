package io.github.rcanbinici.orders.order.application;

public class OrderNotFoundException extends RuntimeException {

	public OrderNotFoundException(String orderId) {
		super("Order '%s' does not exist".formatted(orderId));
	}

}
