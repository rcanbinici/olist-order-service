package io.github.rcanbinici.orders.order.infra;

import java.time.Clock;
import java.time.Instant;

import io.github.rcanbinici.orders.order.application.IdempotencyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Deletes expired idempotency keys. It only frees space: requests ignore an expired key that is still there. */
@Component
class IdempotencyKeyCleanup {

	static final int BATCH_SIZE = 1_000;

	private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanup.class);

	private final IdempotencyKeyRepository keys;

	private final IdempotencyProperties properties;

	private final Clock clock;

	IdempotencyKeyCleanup(IdempotencyKeyRepository keys, IdempotencyProperties properties, Clock clock) {
		this.keys = keys;
		this.properties = properties;
		this.clock = clock;
	}

	/** There is no transaction around the loop, so every batch commits on its own and locks its rows only briefly. */
	void deleteExpiredKeys() {
		Instant limit = clock.instant().minus(properties.retention());
		int total = 0;
		int deleted;
		do {
			deleted = keys.deleteCreatedBefore(limit, BATCH_SIZE);
			total += deleted;
		}
		while (deleted == BATCH_SIZE);
		if (total > 0) {
			log.info("Deleted {} idempotency keys that were created before {}", total, limit);
		}
	}

}
