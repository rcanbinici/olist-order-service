package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.shared.Address;

/** Everything needed to create an order. A null delivery address means "copy the customer's address". */
public record CreateOrderCommand(String customerId, Address deliveryAddress, List<Line> lines,
		List<Payment> payments) {

	public record Line(String productId, String sellerId, BigDecimal price, BigDecimal freightValue,
			Instant shippingLimitAt) {
	}

	public record Payment(PaymentType type, int installments, BigDecimal amount) {
	}

}
