package io.github.rcanbinici.orders.order.application;

import java.time.Instant;
import java.util.Optional;

/** Stores which caller used which idempotency key for which order. Call it only inside the create transaction. */
public interface IdempotencyKeys {

	/**
	 * Stores the key, unless the caller already has it. If another transaction is just storing the same key, this waits
	 * until that one ends.
	 * @return false if the key was already there
	 */
	boolean tryInsert(String caller, String key, String requestFingerprint, String orderId, Instant createdAt);

	Optional<StoredKey> find(String caller, String key);

	/** Deletes this key if it was stored before the limit. */
	void deleteIfCreatedBefore(String caller, String key, Instant limit);

	record StoredKey(String requestFingerprint, String orderId) {
	}

}
