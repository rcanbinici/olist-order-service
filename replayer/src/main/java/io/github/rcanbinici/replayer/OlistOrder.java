package io.github.rcanbinici.replayer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * One historical order.
 *
 * @param customerId the id of the person (customer_unique_id), which is the customer id of the service
 * @param approvedAt null if the data has no such time, like the two after it
 */
record OlistOrder(String id, String customerId, OrderStatus finalStatus, Instant purchasedAt, Instant approvedAt,
		Instant shippedAt, Instant deliveredAt, List<Line> lines, List<Payment> payments) {

	record Line(String productId, String sellerId, BigDecimal price, BigDecimal freightValue) {
	}

	record Payment(String type, int installments, BigDecimal amount) {
	}

}
