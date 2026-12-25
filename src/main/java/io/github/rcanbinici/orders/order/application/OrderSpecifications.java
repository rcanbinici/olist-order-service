package io.github.rcanbinici.orders.order.application;

import java.util.ArrayList;
import java.util.List;

import io.github.rcanbinici.orders.order.domain.Order;
import jakarta.persistence.criteria.Root;
import org.hibernate.query.criteria.JpaSubQuery;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.PredicateSpecification;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.query.QueryUtils;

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

	/**
	 * Selects the orders of one page (a deferred join): a subquery finds their ids, and only these rows are read from
	 * the table. With a plain offset the database would also read every row it skips. The caller has to sort the
	 * result again, because the order of a subquery does not carry over.
	 */
	static Specification<Order> onPage(Specification<Order> condition, Pageable pageable) {
		return (order, query, cb) -> {
			// Paging in a subquery is a Hibernate extension of the JPA criteria API.
			JpaSubQuery<String> ids = (JpaSubQuery<String>) query.subquery(String.class);
			Root<Order> candidate = ids.from(Order.class);
			ids.select(candidate.get("id"));
			ids.where(condition.toPredicate(candidate, query, cb));
			ids.orderBy(QueryUtils.toOrders(pageable.getSort(), candidate, cb));
			ids.offset(pageable.getOffset());
			ids.fetch(pageable.getPageSize());
			return order.get("id").in(ids);
		};
	}

}
