package io.github.rcanbinici.orders.order.infra;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Deletes events that were published long ago. Unpublished events are never deleted. */
@Component
class OutboxCleanup {

	static final int BATCH_SIZE = 1_000;

	private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

	private final OutboxRepository outbox;

	private final OutboxProperties properties;

	private final Clock clock;

	OutboxCleanup(OutboxRepository outbox, OutboxProperties properties, Clock clock) {
		this.outbox = outbox;
		this.properties = properties;
		this.clock = clock;
	}

	/** There is no transaction around the loop, so every batch commits on its own and locks its rows only briefly. */
	void deleteOldEvents() {
		Instant limit = clock.instant().minus(properties.retention());
		int total = 0;
		int deleted;
		do {
			deleted = outbox.deletePublishedBefore(limit, BATCH_SIZE);
			total += deleted;
		}
		while (deleted == BATCH_SIZE);
		if (total > 0) {
			log.info("Deleted {} events that were published before {}", total, limit);
		}
	}

}
