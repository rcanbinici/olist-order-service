package io.github.rcanbinici.orders.order.domain;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Each test runs in a transaction that is rolled back. */
@DataJpaTest
@Import(TestcontainersConfiguration.class)
class OrderRepositoryIT {

	private static final Instant SHIPPING_LIMIT = TestData.PURCHASED_AT.plus(Duration.ofDays(5));

	private final OrderRepository orders;

	private final EntityManager entityManager;

	private final JdbcTemplate jdbc;

	private Customer customer;

	private Product product;

	private Seller seller;

	@Autowired
	OrderRepositoryIT(OrderRepository orders, EntityManager entityManager, JdbcTemplate jdbc) {
		this.orders = orders;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
	}

	@BeforeEach
	void saveReferenceData() {
		Category category = TestData.category();
		customer = TestData.customer();
		product = TestData.product(category);
		seller = TestData.seller();
		entityManager.persist(category);
		entityManager.persist(customer);
		entityManager.persist(product);
		entityManager.persist(seller);
	}

	@Test
	void savesAndReloadsTheWholeAggregate() {
		Order order = orderWithTwoLines();
		order.addPayment(PaymentType.CREDIT_CARD, 3, money("50.00"));
		order.addPayment(PaymentType.VOUCHER, 1, money("20.10"));
		saveAndClear(order);

		Order reloaded = reload(order);

		assertThat(reloaded).isNotSameAs(order);
		assertThat(reloaded.getStatus()).isEqualTo(OrderStatus.CREATED);
		assertThat(reloaded.getPurchasedAt()).isEqualTo(TestData.PURCHASED_AT);
		assertThat(reloaded.getDeliveryAddress()).isEqualTo(TestData.ADDRESS);
		assertThat(reloaded.getCustomer()).isEqualTo(customer);
		assertThat(reloaded.getLines()).extracting(OrderLine::getId)
			.containsExactly(new OrderLineId(order.getId(), 1), new OrderLineId(order.getId(), 2));
		assertThat(reloaded.getLines()).extracting(OrderLine::getPrice)
			.containsExactly(money("10.00"), money("45.10"));
		assertThat(reloaded.getLines()).allSatisfy(line -> {
			assertThat(line.getProduct()).isEqualTo(product);
			assertThat(line.getSeller()).isEqualTo(seller);
			assertThat(line.getShippingLimitAt()).isEqualTo(SHIPPING_LIMIT);
		});
		assertThat(reloaded.getPayments()).extracting(Payment::getId)
			.containsExactly(new PaymentId(order.getId(), 1), new PaymentId(order.getId(), 2));
		assertThat(reloaded.getPayments()).extracting(Payment::getType)
			.containsExactly(PaymentType.CREDIT_CARD, PaymentType.VOUCHER);
	}

	@Test
	void removingALineDeletesItsRow() {
		Order order = orderWithTwoLines();
		saveAndClear(order);

		Order reloaded = reload(order);
		reloaded.removeLine(1);
		saveAndClear(reloaded);

		assertThat(jdbc.queryForList("SELECT line_number FROM order_line WHERE order_id = ?", Integer.class,
				order.getId()))
			.containsExactly(2);
	}

	@Test
	void replacingTheLastLineInOneSaveDoesNotReuseItsNumber() {
		Order order = orderWithTwoLines();
		saveAndClear(order);

		Order reloaded = reload(order);
		reloaded.removeLine(2);
		reloaded.addLine(product, seller, SHIPPING_LIMIT, money("7.00"), money("1.00"));
		saveAndClear(reloaded);

		assertThat(reload(order).getLines()).extracting(OrderLine::getLineNumber).containsExactly(1, 3);
	}

	@Test
	void databaseRejectsANegativePrice() {
		Order order = TestData.order(customer);
		order.addLine(product, seller, SHIPPING_LIMIT, money("-0.01"), money("5.00"));

		assertThatThrownBy(() -> orders.saveAndFlush(order)).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("ck_order_line_price");
	}

	@Test
	void databaseRejectsAnUnknownStatus() {
		Order order = TestData.order(customer);
		orders.saveAndFlush(order);

		// Plain SQL, because the enum cannot express an unknown status.
		assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'lost' WHERE id = ?", order.getId()))
			.isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("ck_orders_status");
	}

	@Test
	void findsACustomersOrdersNewestFirst() {
		Order middle = TestData.order(customer, TestData.PURCHASED_AT.plus(Duration.ofDays(1)));
		Order oldest = TestData.order(customer, TestData.PURCHASED_AT);
		Order newest = TestData.order(customer, TestData.PURCHASED_AT.plus(Duration.ofDays(2)));
		Customer someoneElse = TestData.customer();
		entityManager.persist(someoneElse);
		orders.save(middle);
		orders.save(oldest);
		orders.save(newest);
		orders.save(TestData.order(someoneElse));

		Page<Order> firstPage = orders.findByCustomerIdOrderByPurchasedAtDesc(customer.getId(), PageRequest.of(0, 2));
		Page<Order> secondPage = orders.findByCustomerIdOrderByPurchasedAtDesc(customer.getId(), PageRequest.of(1, 2));

		assertThat(firstPage.getTotalElements()).isEqualTo(3);
		assertThat(firstPage).containsExactly(newest, middle);
		assertThat(secondPage).containsExactly(oldest);
	}

	private Order orderWithTwoLines() {
		Order order = TestData.order(customer);
		order.addLine(product, seller, SHIPPING_LIMIT, money("10.00"), money("5.00"));
		order.addLine(product, seller, SHIPPING_LIMIT, money("45.10"), money("10.00"));
		return order;
	}

	/** Clears the persistence context so the next read comes from the database. */
	private void saveAndClear(Order order) {
		orders.saveAndFlush(order);
		entityManager.clear();
	}

	private Order reload(Order order) {
		return orders.findById(order.getId()).orElseThrow();
	}

}
