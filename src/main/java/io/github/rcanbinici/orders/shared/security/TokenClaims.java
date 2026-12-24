package io.github.rcanbinici.orders.shared.security;

/** Claims that the realm copies from user attributes into the access token. */
public final class TokenClaims {

	public static final String CUSTOMER_ID = "customer_id";

	public static final String SELLER_ID = "seller_id";

	private TokenClaims() {
	}

}
