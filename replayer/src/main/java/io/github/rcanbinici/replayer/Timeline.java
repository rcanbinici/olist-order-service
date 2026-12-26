package io.github.rcanbinici.replayer;

import java.time.Duration;
import java.time.Instant;

/**
 * Converts between history and real time.
 *
 * @param historyStart the history time that is replayed at the real start
 * @param realStart when the replay started
 * @param speed how many seconds of history pass in one real second
 */
record Timeline(Instant historyStart, Instant realStart, double speed) {

	Instant due(Instant historyTime) {
		return realStart.plus(scale(Duration.between(historyStart, historyTime), 1 / speed));
	}

	Instant historyAt(Instant realTime) {
		return historyStart.plus(scale(Duration.between(realStart, realTime), speed));
	}

	// In milliseconds, because at a high speed the nanoseconds of history would not fit into a long.
	private static Duration scale(Duration duration, double factor) {
		return Duration.ofMillis(Math.round(duration.toMillis() * factor));
	}

}
