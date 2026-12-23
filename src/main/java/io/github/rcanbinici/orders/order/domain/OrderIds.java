package io.github.rcanbinici.orders.order.domain;

import java.util.UUID;

/** Generates ids for new orders in the same format as the Olist ids. */
public final class OrderIds {

	private OrderIds() {
	}

	/** Returns a random 32-character lowercase hex id (a UUID without dashes). */
	public static String newId() {
		return UUID.randomUUID().toString().replace("-", "");
	}

}
