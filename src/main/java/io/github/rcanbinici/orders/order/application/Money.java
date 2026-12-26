package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;

final class Money {

	// Two decimals, so that an empty sum is written as 0.00 like every other amount.
	static final BigDecimal ZERO = new BigDecimal("0.00");

	private Money() {
	}

	static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> amount) {
		return items.stream().map(amount).reduce(ZERO, BigDecimal::add);
	}

	/** Always with two decimals, such as "145.00". Every stored amount has at most two, so nothing is rounded. */
	static String toText(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
	}

}
