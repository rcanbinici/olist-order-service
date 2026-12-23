package io.github.rcanbinici.orders.order.api;

/** The format of every id in the API: 32 lowercase hex characters, as in the Olist data. */
final class OlistId {

	static final String PATTERN = "^[0-9a-f]{32}$";

	static final String MESSAGE = "must be 32 lowercase hexadecimal characters";

	private OlistId() {
	}

}
