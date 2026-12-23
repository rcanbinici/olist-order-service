package io.github.rcanbinici.orders.order.domain;

import jakarta.persistence.EnumeratedValue;

public enum OrderStatus {

	CREATED("created"),
	APPROVED("approved"),
	INVOICED("invoiced"),
	PROCESSING("processing"),
	SHIPPED("shipped"),
	DELIVERED("delivered"),
	CANCELED("canceled"),
	UNAVAILABLE("unavailable");

	/** The value stored in the database, spelled as in the Olist data. */
	@EnumeratedValue
	private final String value;

	OrderStatus(String value) {
		this.value = value;
	}

	public String getValue() {
		return value;
	}

}
