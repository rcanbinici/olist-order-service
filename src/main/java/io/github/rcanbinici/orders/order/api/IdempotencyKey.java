package io.github.rcanbinici.orders.order.api;

/** The request header that makes it safe to repeat a create request. */
final class IdempotencyKey {

	static final String HEADER = "Idempotency-Key";

	/** The printable ASCII characters without the space. */
	static final String PATTERN = "^[!-~]{1,255}$";

	static final String MESSAGE = "must be 1 to 255 printable ASCII characters without spaces";

	static final String DESCRIPTION = """
			Makes it safe to repeat the request, for example after a timeout. Use a new random value, such as a UUID, \
			for every order. For 24 hours, the same request with the same key returns the order that already exists \
			instead of creating another one; a different request with the same key is answered with 422. Keys of \
			different users are independent, and a request that fails does not use up its key.

			This follows the IETF draft "The Idempotency-Key HTTP Header Field", with two differences. The key is a plain \
			value and not a quoted string: quotes are ordinary characters, so `"a"` and `a` are two keys. A request \
			that arrives while the first one is still running waits for its result instead of being answered with 409.""";

	private IdempotencyKey() {
	}

}
