package io.github.rcanbinici.replayer;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.Condition;

/** A clock that jumps ahead instead of waiting. */
class FakeTime implements Time {

	static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

	private Instant now = START;

	@Override
	public synchronized Instant now() {
		return now;
	}

	@Override
	public void sleep(Duration duration) {
		advance(duration);
	}

	@Override
	public void await(Condition condition, Duration timeout) {
		advance(timeout);
	}

	synchronized void advance(Duration duration) {
		now = now.plus(duration);
	}

	Duration elapsed() {
		return Duration.between(START, now());
	}

}
