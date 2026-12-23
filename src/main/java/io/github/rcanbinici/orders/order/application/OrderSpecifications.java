package io.github.rcanbinici.orders.order.application;

import java.util.ArrayList;
import java.util.List;

import io.github.rcanbinici.orders.order.domain.Order;
import org.springframework.data.jpa.domain.PredicateSpecification;
import org.springframework.data.jpa.domain.Specification;

/** Turns an {@link OrderFilter} into query conditions. */
final class OrderSpecifications {

	private OrderSpecifications() {
	}

	static Specification<Order> matching(OrderFilter filter) {
		List<PredicateSpecification<Order>> conditions = new ArrayList<>();
		if (filter.status() != null) {
			conditions.add((order, cb) -> cb.equal(order.get("status"), filter.status()));
		}
		if (filter.customerId() != null) {
			conditions.add((order, cb) -> cb.equal(order.get("customer").get("id"), filter.customerId()));
		}
		if (filter.purchasedFrom() != null) {
			conditions.add((order, cb) -> cb.greaterThanOrEqualTo(order.get("purchasedAt"), filter.purchasedFrom()));
		}
		if (filter.purchasedTo() != null) {
			conditions.add((order, cb) -> cb.lessThan(order.get("purchasedAt"), filter.purchasedTo()));
		}
		return Specification.where(PredicateSpecification.allOf(conditions));
	}

}
