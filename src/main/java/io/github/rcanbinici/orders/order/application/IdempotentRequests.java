package io.github.rcanbinici.orders.order.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import io.github.rcanbinici.orders.order.application.IdempotencyKeys.StoredKey;
import org.springframework.stereotype.Component;

/** The rules for idempotency keys: whom a key belongs to, how long it is remembered and what counts as a repetition. */
@Component
class IdempotentRequests {

	private final IdempotencyKeys keys;

	private final IdempotencyProperties properties;

	private final OrderMetrics metrics;

	private final Clock clock;

	IdempotentRequests(IdempotencyKeys keys, IdempotencyProperties properties, OrderMetrics metrics, Clock clock) {
		this.keys = keys;
		this.properties = properties;
		this.metrics = metrics;
		this.clock = clock;
	}

	/**
	 * Claims the key for a new order, or finds the order that an earlier request with this key created. Call it first
	 * in the transaction that creates the order: if that fails, the rollback frees the key again.
	 * <p>
	 * Two requests with the same key cannot both create an order. The primary key lets only one of them insert its row.
	 * The other insert waits until the first transaction ends. If that rolled back, the waiting insert succeeds. If it
	 * committed, the insert does nothing, and the following query sees the committed row together with its order,
	 * because under READ COMMITTED every statement sees what was committed before it started.
	 * @return the id of the existing order, or empty if the caller must now create the order with the new id
	 * @throws IdempotencyKeyReusedException if the earlier request was a different one
	 */
	Optional<String> claim(String caller, String key, CreateOrderCommand command, String newOrderId) {
		String fingerprint = RequestFingerprint.of(command);
		Instant now = clock.instant();
		// The cleanup runs only now and then, so an expired key can still be there.
		keys.deleteIfCreatedBefore(caller, key, now.minus(properties.retention()));
		while (!keys.tryInsert(caller, key, fingerprint, newOrderId, now)) {
			Optional<StoredKey> stored = keys.find(caller, key);
			if (stored.isPresent()) {
				if (!stored.get().requestFingerprint().equals(fingerprint)) {
					metrics.keyReused();
					throw new IdempotencyKeyReusedException();
				}
				return Optional.of(stored.get().orderId());
			}
			// The key expired just now, and the cleanup deleted it between the two statements. So it is free.
		}
		return Optional.empty();
	}

}
