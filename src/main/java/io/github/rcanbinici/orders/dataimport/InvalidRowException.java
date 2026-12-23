package io.github.rcanbinici.orders.dataimport;

/** A row that must not be imported. The message is the reason. */
class InvalidRowException extends RuntimeException {

	InvalidRowException(String reason) {
		super(reason);
	}

}
