package io.github.rcanbinici.orders.order.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.springframework.cache.interceptor.LoggingCacheErrorHandler;

/**
 * Ignores cache errors, so the caller falls back to the database. While Redis is down every request causes errors, so at
 * most one per minute is logged as a warning and the rest at debug level.
 */
class ThrottledCacheErrorHandler extends LoggingCacheErrorHandler {

	private static final Duration WARNING_INTERVAL = Duration.ofMinutes(1);

	private final Clock clock;

	private final AtomicReference<Instant> nextWarning = new AtomicReference<>(Instant.MIN);

	ThrottledCacheErrorHandler(Clock clock) {
		super(ThrottledCacheErrorHandler.class.getName(), true);
		this.clock = clock;
	}

	@Override
	protected void logCacheError(Supplier<String> message, RuntimeException exception) {
		if (isWarningDue()) {
			getLogger().warn(message.get() + ". The service continues without the cache; further errors in the next "
					+ "minute are logged at debug level.", exception);
		}
		else if (getLogger().isDebugEnabled()) {
			getLogger().debug(message.get(), exception);
		}
	}

	/** Of several requests that fail at the same moment, only one gets true. */
	private boolean isWarningDue() {
		Instant now = clock.instant();
		Instant due = nextWarning.get();
		return !now.isBefore(due) && nextWarning.compareAndSet(due, now.plus(WARNING_INTERVAL));
	}

}
