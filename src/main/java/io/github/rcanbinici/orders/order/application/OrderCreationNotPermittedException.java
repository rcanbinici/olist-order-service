package io.github.rcanbinici.orders.order.application;

/** Thrown when the caller may create orders, but not for this customer. */
public class OrderCreationNotPermittedException extends RuntimeException {

	public OrderCreationNotPermittedException(String customerId) {
		super("The caller may not create orders for customer '%s'".formatted(customerId));
	}

}
