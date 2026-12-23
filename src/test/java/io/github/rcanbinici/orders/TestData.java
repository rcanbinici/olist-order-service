package io.github.rcanbinici.orders;

import java.math.BigDecimal;
import java.time.Instant;

import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.shared.Address;

/** Builds valid, unsaved entities. Each call uses a new random id. */
public final class TestData {

	public static final Instant PURCHASED_AT = Instant.parse("2018-03-01T10:15:30Z");

	// The leading zero matters: it is why zip prefixes are stored as text.
	public static final Address ADDRESS = new Address("01310", "sao paulo", "SP");

	private TestData() {
	}

	public static Customer customer() {
		return new Customer(OrderIds.newId(), ADDRESS);
	}

	public static Seller seller() {
		return new Seller(OrderIds.newId(), ADDRESS);
	}

	public static Category category() {
		return new Category("beleza_saude", "health_beauty");
	}

	public static Product product(Category category) {
		return new Product(OrderIds.newId(), category, 40, 287, 1, 225, 16, 10, 14);
	}

	public static Order order(Customer customer) {
		return order(customer, PURCHASED_AT);
	}

	public static Order order(Customer customer, Instant purchasedAt) {
		return new Order(OrderIds.newId(), customer, OrderStatus.CREATED, purchasedAt, ADDRESS);
	}

	public static BigDecimal money(String amount) {
		return new BigDecimal(amount);
	}

}
