package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.time.Instant;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderLineTotals;
import io.github.rcanbinici.orders.order.domain.OrderStatus;

/** The total is price plus freight of all lines: itemsTotal + freightTotal of the order detail. */
public record OrderSummary(String id, String customerId, OrderStatus status, Instant purchasedAt, int lineCount,
		BigDecimal total) {

	/** Takes the totals from the database instead of the order's lines, which would be loaded order by order. */
	public static OrderSummary from(Order order, OrderLineTotals totals) {
		return new OrderSummary(order.getId(), order.getCustomer().getId(), order.getStatus(), order.getPurchasedAt(),
				Math.toIntExact(totals.lineCount()), totals.total());
	}

}
