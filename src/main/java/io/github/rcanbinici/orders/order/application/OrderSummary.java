package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.time.Instant;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderStatus;

/** The total is price plus freight of all lines: itemsTotal + freightTotal of the order detail. */
public record OrderSummary(String id, String customerId, OrderStatus status, Instant purchasedAt, int lineCount,
		BigDecimal total) {

	public static OrderSummary from(Order order) {
		return new OrderSummary(order.getId(), order.getCustomer().getId(), order.getStatus(), order.getPurchasedAt(),
				order.getLines().size(),
				Money.sum(order.getLines(), line -> line.getPrice().add(line.getFreightValue())));
	}

}
