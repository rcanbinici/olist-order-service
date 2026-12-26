package io.github.rcanbinici.replayer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What to do for one historical order: first the create, then the status changes, with times that never go backwards.
 *
 * @param skipReason why the order is not sent at all, or null
 */
record OrderPlan(OlistOrder order, List<Step> steps, String skipReason) {

	/** The API has no way to send the "not_defined" of three historical payments. */
	private static final Set<String> ACCEPTED_PAYMENT_TYPES = Set.of("credit_card", "boleto", "voucher", "debit_card");

	/** The order reaches the status at this time of the history; the first step creates it. */
	record Step(OrderStatus status, Instant at) {
	}

	static OrderPlan of(OlistOrder order) {
		return new OrderPlan(order, steps(order), skipReason(order));
	}

	private static String skipReason(OlistOrder order) {
		if (order.lines().isEmpty()) {
			return "no items";
		}
		if (order.payments().isEmpty()) {
			return "no payments";
		}
		for (OlistOrder.Payment payment : order.payments()) {
			if (!ACCEPTED_PAYMENT_TYPES.contains(payment.type())) {
				return "payment type " + payment.type();
			}
		}
		return null;
	}

	private static List<Step> steps(OlistOrder order) {
		List<Step> steps = new ArrayList<>();
		Instant time = order.purchasedAt();
		for (OrderStatus status : path(order)) {
			Instant recorded = recordedTime(order, status);
			if (recorded != null && recorded.isAfter(time)) {
				time = recorded;
			}
			steps.add(new Step(status, time));
		}
		return List.copyOf(steps);
	}

	private static List<OrderStatus> path(OlistOrder order) {
		OrderStatus last = order.finalStatus();
		if (OrderStatus.LIFECYCLE.contains(last)) {
			return OrderStatus.LIFECYCLE.subList(0, OrderStatus.LIFECYCLE.indexOf(last) + 1);
		}
		int reached = OrderStatus.LIFECYCLE.indexOf(lastRecorded(order));
		// The data can show a status from which the lifecycle allows no way out, such as canceled after delivery.
		while (!OrderStatus.LIFECYCLE.get(reached).canChangeTo(last)) {
			reached--;
		}
		return Stream.concat(OrderStatus.LIFECYCLE.subList(0, reached + 1).stream(), Stream.of(last)).toList();
	}

	/** How far a canceled or unavailable order got, according to its timestamps. */
	private static OrderStatus lastRecorded(OlistOrder order) {
		if (order.deliveredAt() != null) {
			return OrderStatus.DELIVERED;
		}
		if (order.shippedAt() != null) {
			return OrderStatus.SHIPPED;
		}
		// An order can become unavailable only after its approval, even if the data has no time for it.
		if (order.approvedAt() != null || order.finalStatus() == OrderStatus.UNAVAILABLE) {
			return OrderStatus.APPROVED;
		}
		return OrderStatus.CREATED;
	}

	private static Instant recordedTime(OlistOrder order, OrderStatus status) {
		return switch (status) {
			case CREATED -> order.purchasedAt();
			case APPROVED -> order.approvedAt();
			// Olist has no times for the first two, so they happen right before the order is shipped.
			case INVOICED, PROCESSING, SHIPPED -> order.shippedAt();
			case DELIVERED -> order.deliveredAt();
			case CANCELED, UNAVAILABLE -> lastTime(order);
		};
	}

	private static Instant lastTime(OlistOrder order) {
		return Stream.of(order.purchasedAt(), order.approvedAt(), order.shippedAt(), order.deliveredAt())
			.filter(time -> time != null)
			.max(Instant::compareTo)
			.orElseThrow();
	}

}
