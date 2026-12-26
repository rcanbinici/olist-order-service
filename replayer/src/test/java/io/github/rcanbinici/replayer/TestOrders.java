package io.github.rcanbinici.replayer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Made-up orders. Their times are hours after PURCHASED_AT. */
final class TestOrders {

	static final Instant PURCHASED_AT = Instant.parse("2017-05-01T12:00:00Z");

	private static final List<OlistOrder.Line> LINES = List
		.of(new OlistOrder.Line("p".repeat(32), "s".repeat(32), new BigDecimal("10.00"), new BigDecimal("2.50")));

	private TestOrders() {
	}

	static OlistOrder order(String id, OrderStatus status, Integer purchased, Integer approved, Integer shipped,
			Integer delivered) {
		return new OlistOrder(id, "customer-of-" + id, status, at(purchased), at(approved), at(shipped), at(delivered),
				LINES, List.of(payment("credit_card")));
	}

	static OlistOrder withContent(List<OlistOrder.Line> lines, List<OlistOrder.Payment> payments) {
		return new OlistOrder("order", "customer", OrderStatus.CREATED, PURCHASED_AT, null, null, null, lines, payments);
	}

	static List<OlistOrder.Line> lines() {
		return LINES;
	}

	static OlistOrder.Payment payment(String type) {
		return new OlistOrder.Payment(type, 1, new BigDecimal("12.50"));
	}

	private static Instant at(Integer hours) {
		return hours == null ? null : PURCHASED_AT.plus(Duration.ofHours(hours));
	}

}
