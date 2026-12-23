package io.github.rcanbinici.orders.order.application;

/** Thrown when a new order has no delivery address and the customer has no complete address to copy. */
public class DeliveryAddressRequiredException extends RuntimeException {

	public DeliveryAddressRequiredException(String customerId) {
		super("Customer '%s' has no complete address, so the order needs a deliveryAddress".formatted(customerId));
	}

}
