package io.github.rcanbinici.orders.order.domain;

import java.math.BigDecimal;

/** How many lines an order has, and the sum of their prices and freight values. */
public record OrderLineTotals(String orderId, long lineCount, BigDecimal total) {
}
