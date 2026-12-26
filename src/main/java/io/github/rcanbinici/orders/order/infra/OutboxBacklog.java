package io.github.rcanbinici.orders.order.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import io.github.rcanbinici.orders.order.infra.OutboxRepository.Backlog;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Shows how many events wait in the outbox and for how long. The gauges return the values of the last refresh instead of
 * asking the database: otherwise a scrape would wait for a database that is down, and all other metrics would be missing
 * just when they are needed.
 */
@Component
class OutboxBacklog {

	private static final Logger log = LoggerFactory.getLogger(OutboxBacklog.class);

	private static final Duration WARNING_INTERVAL = Duration.ofMinutes(1);

	private static final Values UNKNOWN = new Values(Double.NaN, Double.NaN);

	private final OutboxRepository outbox;

	private final Clock clock;

	private volatile Values values = UNKNOWN;

	private Instant nextWarning = Instant.MIN;

	OutboxBacklog(OutboxRepository outbox, Clock clock, MeterRegistry registry) {
		this.outbox = outbox;
		this.clock = clock;
		Gauge.builder("orders.outbox.unpublished", () -> values.events())
			.description("Events in the outbox that are not published yet")
			.register(registry);
		Gauge.builder("orders.outbox.oldest.age", () -> values.oldestAge())
			.description("Age of the oldest event that is not published yet; 0 if there is none")
			.baseUnit("seconds")
			.register(registry);
	}

	/** After an error the values are unknown, not the old ones: an outage must not look like a quiet outbox. */
	synchronized void refresh() {
		try {
			Backlog backlog = outbox.findBacklog();
			values = new Values(backlog.events(), ageInSeconds(backlog.oldest()));
		}
		catch (DataAccessException ex) {
			values = UNKNOWN;
			warn(ex);
		}
	}

	private double ageInSeconds(Instant oldest) {
		if (oldest == null) {
			return 0;
		}
		// Another instance with a faster clock may have written the event.
		return Math.max(0, Duration.between(oldest, clock.instant()).toMillis() / 1000.0);
	}

	private void warn(DataAccessException ex) {
		Instant now = clock.instant();
		if (!now.isBefore(nextWarning)) {
			nextWarning = now.plus(WARNING_INTERVAL);
			log.warn("Could not read the outbox metrics; further errors in the next minute are not logged: {}",
					ex.getMostSpecificCause().toString());
		}
	}

	private record Values(double events, double oldestAge) {
	}

}
