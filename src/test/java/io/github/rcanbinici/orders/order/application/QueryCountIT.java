package io.github.rcanbinici.orders.order.application;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Pins the number of SQL statements per read request, so that an N+1 query cannot come back unnoticed. The numbers do
 * not depend on how many orders a page has or how many lines an order has. There is no cache in this test.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Import({ TestcontainersConfiguration.class, OrderService.class, OrderDetailReader.class })
class QueryCountIT {

	private static final int ORDERS = 24;

	private static final int ORDERS_OF_CUSTOMER = 6;

	/** The first page as the controller requests it. */
	private static final Pageable FIRST_PAGE = PageRequest.of(0, 20,
			Sort.by(Sort.Direction.DESC, "purchasedAt", "id"));

	private static final OrderFilter NO_FILTER = new OrderFilter(null, null, null, null);

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	private final OrderService orderService;

	private final EntityManager entityManager;

	private final Statistics statistics;

	/** Needed to create the service; reading orders does not use it. */
	@MockitoBean
	private Clock clock;

	/** Needed to create the service; only changes write events. */
	@MockitoBean
	private OrderEvents events;

	/** Needed to create the service; only creating an order uses it. */
	@MockitoBean
	private IdempotentRequests idempotentRequests;

	/** Needed to create the service; only creating and changing orders counts something. */
	@MockitoBean
	private OrderMetrics metrics;

	private Customer customer;

	private Seller seller;

	private Order order;

	@Autowired
	QueryCountIT(OrderService orderService, EntityManager entityManager) {
		this.orderService = orderService;
		this.entityManager = entityManager;
		this.statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
	}

	/** Every order has three lines with different products of two categories, two sellers and two payments. */
	@BeforeEach
	void seed() {
		customer = persist(TestData.customer());
		Customer otherCustomer = persist(TestData.customer());
		seller = persist(TestData.seller());
		Seller otherSeller = persist(TestData.seller());
		Category translated = persist(TestData.category());
		Category untranslated = persist(new Category("pc_gamer", null));
		List<Product> products = List.of(persist(TestData.product(translated)),
				persist(TestData.product(translated)), persist(TestData.product(untranslated)));

		for (int i = 0; i < ORDERS; i++) {
			order = TestData.order(i < ORDERS_OF_CUSTOMER ? customer : otherCustomer,
					TestData.PURCHASED_AT.plus(Duration.ofHours(i)));
			for (Product product : products) {
				order.addLine(product, product == products.getFirst() ? seller : otherSeller, null, money("10.00"),
						money("2.00"));
			}
			order.addPayment(PaymentType.CREDIT_CARD, 3, money("30.00"));
			order.addPayment(PaymentType.VOUCHER, 1, money("6.00"));
			persist(order);
		}
	}

	@Test
	void detail() {
		long statements = countStatements(() -> {
			OrderDetail detail = orderService.get(ADMIN, order.getId());
			assertThat(detail.lines()).hasSize(3);
			assertThat(detail.payments()).hasSize(2);
			return detail;
		});

		// The order with its lines, products and categories, and the payments.
		assertThat(statements).isEqualTo(2);
	}

	@Test
	void listPageOfAdmin() {
		// Page, line totals and count.
		assertThat(countStatements(() -> list(ADMIN, 20, ORDERS))).isEqualTo(3);
	}

	@Test
	void listOfCustomer() {
		Actor actor = new Actor("customer", Set.of(Role.CUSTOMER), customer.getId(), null);

		// Page and line totals. A first page that is not full needs no count query.
		assertThat(countStatements(() -> list(actor, ORDERS_OF_CUSTOMER, ORDERS_OF_CUSTOMER))).isEqualTo(2);
	}

	@Test
	void listOfSeller() {
		Actor actor = new Actor("seller", Set.of(Role.SELLER), null, seller.getId());

		// Page, line totals and count.
		assertThat(countStatements(() -> list(actor, 20, ORDERS))).isEqualTo(3);
	}

	private Page<OrderSummary> list(Actor actor, int expectedOrders, int expectedTotal) {
		Page<OrderSummary> page = orderService.list(actor, NO_FILTER, FIRST_PAGE);
		assertThat(page.getContent()).hasSize(expectedOrders).allSatisfy(o -> assertThat(o.lineCount()).isEqualTo(3));
		assertThat(page.getTotalElements()).isEqualTo(expectedTotal);
		return page;
	}

	/** Starts with an empty persistence context, as every request does. */
	private long countStatements(Supplier<?> request) {
		entityManager.flush();
		entityManager.clear();
		statistics.clear();
		request.get();
		return statistics.getPrepareStatementCount();
	}

	private <T> T persist(T entity) {
		entityManager.persist(entity);
		return entity;
	}

}
