package io.github.rcanbinici.orders.order.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderLine;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

/** The rules for who may see, create and change which orders. */
final class OrderAccess {

	private static final Set<OrderStatus> CANCELABLE_BY_CUSTOMER = Set.of(OrderStatus.CREATED, OrderStatus.APPROVED,
			OrderStatus.INVOICED, OrderStatus.PROCESSING);

	private OrderAccess() {
	}

	static boolean canCreateFor(Actor actor, String customerId) {
		return actor.isAdmin() || actor.isCustomer(customerId);
	}

	/** The same rule as {@link #visibleTo}, for an order that is already loaded. */
	static boolean canSee(Actor actor, Order order) {
		return actor.isAdmin() || actor.isCustomer(order.getCustomer().getId())
				|| order.getLines().stream().anyMatch(line -> actor.isSeller(line.getSeller().getId()));
	}

	/** The same rule as {@link #canSee(Actor, Order)}, for an order that may come from the cache. */
	static boolean canSee(Actor actor, OrderDetail order) {
		return actor.isAdmin() || actor.isCustomer(order.customerId())
				|| order.lines().stream().anyMatch(line -> actor.isSeller(line.sellerId()));
	}

	/** The same rule as {@link #canSee(Actor, Order)}, as a query condition. */
	static Specification<Order> visibleTo(Actor actor) {
		return (order, query, cb) -> {
			if (actor.isAdmin()) {
				return cb.conjunction();
			}
			List<Predicate> reasons = new ArrayList<>();
			if (actor.roles().contains(Role.CUSTOMER)) {
				reasons.add(cb.equal(order.get("customer").get("id"), actor.customerId()));
			}
			if (actor.roles().contains(Role.SELLER)) {
				reasons.add(hasLineOf(actor.sellerId(), order, query, cb));
			}
			// Without any reason this is false, so a caller without a role sees nothing.
			return cb.or(reasons.toArray(Predicate[]::new));
		};
	}

	/** Call only for an order the actor can see and a change the lifecycle allows. */
	static boolean canChangeStatus(Actor actor, Order order, OrderStatus newStatus) {
		if (actor.isAdmin()) {
			return true;
		}
		return switch (newStatus) {
			case INVOICED, PROCESSING, SHIPPED, UNAVAILABLE -> isSoleSeller(actor, order);
			case CANCELED -> actor.isCustomer(order.getCustomer().getId())
					&& CANCELABLE_BY_CUSTOMER.contains(order.getStatus());
			// An admin stands in for the payment provider and the carrier.
			case CREATED, APPROVED, DELIVERED -> false;
		};
	}

	private static boolean isSoleSeller(Actor actor, Order order) {
		return !order.getLines().isEmpty()
				&& order.getLines().stream().allMatch(line -> actor.isSeller(line.getSeller().getId()));
	}

	// Not a join: that would repeat an order for each of its lines and make the page counts wrong.
	private static Predicate hasLineOf(String sellerId, Root<Order> order, CriteriaQuery<?> query, CriteriaBuilder cb) {
		Subquery<Integer> lines = query.subquery(Integer.class);
		Root<OrderLine> line = lines.from(OrderLine.class);
		lines.select(cb.literal(1))
			.where(cb.equal(line.get("order"), order), cb.equal(line.get("seller").get("id"), sellerId));
		return cb.exists(lines);
	}

}
