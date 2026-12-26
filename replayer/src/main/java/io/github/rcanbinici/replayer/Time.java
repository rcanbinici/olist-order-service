package io.github.rcanbinici.replayer;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.Condition;

/** The clock and every way of waiting for it, so that tests can replay months without waiting. */
interface Time {

	Instant now();

	void sleep(Duration duration) throws InterruptedException;

	/** Waits for a signal, but not longer than the timeout. The caller holds the lock of the condition. */
	void await(Condition condition, Duration timeout) throws InterruptedException;

	static Time system() {
		return new Time() {

			@Override
			public Instant now() {
				return Instant.now();
			}

			@Override
			public void sleep(Duration duration) throws InterruptedException {
				Thread.sleep(duration);
			}

			@Override
			public void await(Condition condition, Duration timeout) throws InterruptedException {
				condition.awaitNanos(timeout.toNanos());
			}

		};
	}

}
