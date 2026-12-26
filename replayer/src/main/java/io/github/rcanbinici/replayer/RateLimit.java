package io.github.rcanbinici.replayer;

import java.time.Duration;
import java.time.Instant;

/** Spaces the requests of all workers evenly, so that there are never more than the given number per second. */
class RateLimit {

	private final Time time;

	private final Duration interval;

	private Instant nextFree = Instant.MIN;

	RateLimit(double requestsPerSecond, Time time) {
		this.interval = Duration.ofNanos((long) Math.ceil(1_000_000_000 / requestsPerSecond));
		this.time = time;
	}

	static RateLimit none(Time time) {
		return new RateLimit(Double.POSITIVE_INFINITY, time);
	}

	/** Waits until the next request may be sent. */
	void acquire() throws InterruptedException {
		Duration wait = reserve();
		if (wait.isPositive()) {
			time.sleep(wait);
		}
	}

	private synchronized Duration reserve() {
		Instant now = time.now();
		Instant slot = nextFree.isAfter(now) ? nextFree : now;
		nextFree = slot.plus(interval);
		return Duration.between(now, slot);
	}

}
