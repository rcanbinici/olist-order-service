package io.github.rcanbinici.orders.order.api;

/** Thrown for a query parameter that is well-formed but not usable. */
class InvalidParameterException extends RuntimeException {

	InvalidParameterException(String message) {
		super(message);
	}

}
