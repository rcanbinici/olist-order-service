package io.github.rcanbinici.orders.order.application;

/** Thrown when a caller uses an idempotency key again for a different request. */
public class IdempotencyKeyReusedException extends RuntimeException {

	public IdempotencyKeyReusedException() {
		super("This Idempotency-Key was already used for a different request. Use a new key for a new order.");
	}

}
