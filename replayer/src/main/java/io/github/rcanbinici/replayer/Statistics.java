package io.github.rcanbinici.replayer;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Counts what this process has done. */
class Statistics {

	private int created;

	private int createdBefore;

	private int statusChanges;

	private Duration maxLag = Duration.ZERO;

	private final Map<String, Integer> skipped = new TreeMap<>();

	/**
	 * @param repeated true if the order already existed, because an earlier answer got lost
	 */
	synchronized void orderCreated(boolean repeated) {
		created++;
		if (repeated) {
			createdBefore++;
		}
	}

	synchronized void statusChanged() {
		statusChanges++;
	}

	synchronized void orderSkipped(String reason) {
		skipped.merge(reason, 1, Integer::sum);
	}

	synchronized void lagged(Duration lag) {
		if (lag.compareTo(maxLag) > 0) {
			maxLag = lag;
		}
	}

	synchronized Duration maxLag() {
		return maxLag;
	}

	synchronized String line() {
		return "%d created, %d status changes, %d skipped".formatted(created, statusChanges, skippedOrders());
	}

	synchronized String summary(Duration duration, long requests) {
		StringBuilder text = new StringBuilder();
		text.append("  Orders created:  %d (%d of them already existed)%n".formatted(created, createdBefore));
		text.append("  Status changes:  %d%n".formatted(statusChanges));
		text.append("  Orders skipped:  %d%n".formatted(skippedOrders()));
		skipped.forEach((reason, count) -> text.append("    %d x %s%n".formatted(count, reason)));
		text.append("  Duration:        %s s%n".formatted(seconds(duration)));
		text.append("  Requests:        %d (%s per second)%n".formatted(requests,
				decimal(requests * 1000.0 / Math.max(1, duration.toMillis()))));
		text.append("  Largest lag:     %s s".formatted(seconds(maxLag)));
		return text.toString();
	}

	static String seconds(Duration duration) {
		return decimal(duration.toMillis() / 1000.0);
	}

	private static String decimal(double number) {
		return String.format(Locale.ROOT, "%.1f", number);
	}

	private int skippedOrders() {
		return skipped.values().stream().mapToInt(Integer::intValue).sum();
	}

}
