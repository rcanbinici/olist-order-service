package io.github.rcanbinici.orders.order.application;

import java.util.Set;

/**
 * Who is calling. The customer id is set for the role CUSTOMER and the seller id for SELLER. A caller with
 * several roles has the rights of all of them.
 */
public record Actor(String userId, Set<Role> roles, String customerId, String sellerId) {

	public Actor {
		roles = Set.copyOf(roles);
		if (roles.contains(Role.CUSTOMER) && customerId == null) {
			throw new IllegalArgumentException("A customer needs a customer id");
		}
		if (roles.contains(Role.SELLER) && sellerId == null) {
			throw new IllegalArgumentException("A seller needs a seller id");
		}
	}

	boolean isAdmin() {
		return roles.contains(Role.ADMIN);
	}

	boolean isCustomer(String id) {
		return roles.contains(Role.CUSTOMER) && customerId.equals(id);
	}

	boolean isSeller(String id) {
		return roles.contains(Role.SELLER) && sellerId.equals(id);
	}

}
