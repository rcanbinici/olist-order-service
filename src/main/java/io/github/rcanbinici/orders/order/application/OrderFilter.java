package io.github.rcanbinici.orders.order.application;

import java.time.Instant;

import io.github.rcanbinici.orders.order.domain.OrderStatus;

/** Filters for the order list. A null value means "no filter"; purchasedFrom is inclusive, purchasedTo exclusive. */
public record OrderFilter(OrderStatus status, String customerId, Instant purchasedFrom, Instant purchasedTo) {
}
