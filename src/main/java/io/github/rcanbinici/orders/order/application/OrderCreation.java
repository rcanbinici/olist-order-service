package io.github.rcanbinici.orders.order.application;

/**
 * The answer to a create request with an idempotency key.
 *
 * @param order the order as it is now
 * @param replayed true if an earlier request with the same key created the order
 */
public record OrderCreation(OrderDetail order, boolean replayed) {
}
