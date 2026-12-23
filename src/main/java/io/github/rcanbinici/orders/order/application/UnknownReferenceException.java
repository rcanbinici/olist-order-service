package io.github.rcanbinici.orders.order.application;

import java.util.List;

/** Thrown when a new order refers to customers, products or sellers that do not exist. */
public class UnknownReferenceException extends RuntimeException {

	private final List<UnknownReference> unknownReferences;

	public UnknownReferenceException(List<UnknownReference> unknownReferences) {
		super("The order refers to ids that do not exist");
		this.unknownReferences = List.copyOf(unknownReferences);
	}

	public List<UnknownReference> getUnknownReferences() {
		return unknownReferences;
	}

	/** The type is "customer", "product" or "seller". */
	public record UnknownReference(String type, String id) {
	}

}
