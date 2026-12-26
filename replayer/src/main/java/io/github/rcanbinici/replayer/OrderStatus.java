package io.github.rcanbinici.replayer;

import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonValue;

/** The statuses and transitions of the service's API; keep them the same as in its OrderStatus. */
enum OrderStatus {

	CREATED("created"),
	APPROVED("approved"),
	INVOICED("invoiced"),
	PROCESSING("processing"),
	SHIPPED("shipped"),
	DELIVERED("delivered"),
	CANCELED("canceled"),
	UNAVAILABLE("unavailable");

	/** The way of an order without problems. */
	static final List<OrderStatus> LIFECYCLE = List.of(CREATED, APPROVED, INVOICED, PROCESSING, SHIPPED, DELIVERED);

	private final String value;

	OrderStatus(String value) {
		this.value = value;
	}

	/** The spelling of the API and of the Olist data. */
	@JsonValue
	String getValue() {
		return value;
	}

	static OrderStatus fromValue(String value) {
		for (OrderStatus status : values()) {
			if (status.value.equals(value)) {
				return status;
			}
		}
		throw new IllegalArgumentException("Unknown order status: " + value);
	}

	boolean canChangeTo(OrderStatus target) {
		return allowedNext().contains(target);
	}

	private Set<OrderStatus> allowedNext() {
		return switch (this) {
			case CREATED -> Set.of(APPROVED, CANCELED);
			case APPROVED -> Set.of(INVOICED, CANCELED, UNAVAILABLE);
			case INVOICED -> Set.of(PROCESSING, CANCELED, UNAVAILABLE);
			case PROCESSING -> Set.of(SHIPPED, CANCELED, UNAVAILABLE);
			case SHIPPED -> Set.of(DELIVERED, CANCELED);
			case DELIVERED, CANCELED, UNAVAILABLE -> Set.of();
		};
	}

}
