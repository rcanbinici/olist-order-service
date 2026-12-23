package io.github.rcanbinici.orders.order.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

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

	/** Finds the constant for a stored value; the match is exact, so "SHIPPED" is unknown. */
	public static OrderStatus fromValue(String value) {
		for (OrderStatus status : values()) {
			if (status.value.equals(value)) {
				return status;
			}
		}
		throw new IllegalArgumentException("Unknown order status: " + value);
	}

	/** The statuses an order may move to from this one, in lifecycle order; empty if this status is final. */
	public Set<OrderStatus> allowedNext() {
		return switch (this) {
			case CREATED -> setOf(APPROVED, CANCELED);
			case APPROVED -> setOf(INVOICED, CANCELED, UNAVAILABLE);
			case INVOICED -> setOf(PROCESSING, CANCELED, UNAVAILABLE);
			case PROCESSING -> setOf(SHIPPED, CANCELED, UNAVAILABLE);
			case SHIPPED -> setOf(DELIVERED, CANCELED);
			case DELIVERED, CANCELED, UNAVAILABLE -> Set.of();
		};
	}

	public boolean canChangeTo(OrderStatus target) {
		return allowedNext().contains(target);
	}

	// Set.of has no fixed iteration order; an EnumSet keeps the order of the constants.
	private static Set<OrderStatus> setOf(OrderStatus first, OrderStatus... rest) {
		return Collections.unmodifiableSet(EnumSet.of(first, rest));
	}

}
