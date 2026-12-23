package io.github.rcanbinici.orders.order.api;

import java.beans.PropertyEditorSupport;

import io.github.rcanbinici.orders.order.domain.OrderStatus;

/**
 * Reads a status query parameter by its stored value. This is an editor and not a Converter because Spring
 * retries a failed enum conversion with the constant name, which would let "SHIPPED" through.
 */
class OrderStatusEditor extends PropertyEditorSupport {

	@Override
	public void setAsText(String value) {
		setValue(OrderStatus.fromValue(value));
	}

}
