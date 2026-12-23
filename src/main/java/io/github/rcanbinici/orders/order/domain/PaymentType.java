package io.github.rcanbinici.orders.order.domain;

import jakarta.persistence.EnumeratedValue;

public enum PaymentType {

	CREDIT_CARD("credit_card"),
	BOLETO("boleto"),
	VOUCHER("voucher"),
	DEBIT_CARD("debit_card"),
	NOT_DEFINED("not_defined");

	/** The value stored in the database, spelled as in the Olist data. */
	@EnumeratedValue
	private final String value;

	PaymentType(String value) {
		this.value = value;
	}

	public String getValue() {
		return value;
	}

	/** Finds the constant for a stored value; the match is exact, so "BOLETO" is unknown. */
	public static PaymentType fromValue(String value) {
		for (PaymentType type : values()) {
			if (type.value.equals(value)) {
				return type;
			}
		}
		throw new IllegalArgumentException("Unknown payment type: " + value);
	}

}
