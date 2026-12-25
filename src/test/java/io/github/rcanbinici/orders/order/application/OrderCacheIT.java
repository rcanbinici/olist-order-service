package io.github.rcanbinici.orders.order.application;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Set;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.CategoryRepository;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Order details in a real Redis. The service commits, so the test deletes its own data. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OrderCacheIT {

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	@Autowired
	private OrderService orderService;

	@Autowired
	private OrderRepository orders;

	@Autowired
	private CustomerRepository customers;

	@Autowired
	private CategoryRepository categories;

	@Autowired
	private ProductRepository products;

	@Autowired
	private SellerRepository sellers;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transaction;

	private Order order;

	@BeforeEach
	void saveOrder() {
		Customer customer = customers.save(TestData.customer());
		Category category = categories.save(TestData.category());
		Product product = products.save(TestData.product(category));
		Seller seller = sellers.save(TestData.seller());
		order = TestData.order(customer);
		order.addLine(product, seller, TestData.PURCHASED_AT.plusNanos(123_456_000), money("10.00"), money("2.50"));
		order.addPayment(PaymentType.CREDIT_CARD, 3, money("12.50"));
		orders.save(order);
	}

	@AfterEach
	void deleteData() {
		orders.deleteAll();
		products.deleteAll();
		categories.deleteAll();
		sellers.deleteAll();
		customers.deleteAll();
	}

	@Test
	void theSecondReadComesFromTheCacheAndIsEqualToTheFirst() {
		OrderDetail fromDatabase = orderService.get(ADMIN, order.getId());
		// Behind the service's back, so only a cached order still has the old city.
		jdbc.update("UPDATE orders SET delivery_city = 'elsewhere' WHERE id = ?", order.getId());

		assertThat(orderService.get(ADMIN, order.getId())).isEqualTo(fromDatabase);
		assertThat(redis.getExpire(key())).isBetween(1L, 600L);
	}

	@Test
	void aStatusChangeEvictsTheOrder() {
		orderService.get(ADMIN, order.getId());

		orderService.changeStatus(ADMIN, order.getId(), OrderStatus.APPROVED);

		assertThat(redis.hasKey(key())).isFalse();
		assertThat(orderService.get(ADMIN, order.getId()).status()).isEqualTo(OrderStatus.APPROVED);
	}

	/** Before the commit other transactions still read the old state, so they would put it back into the cache. */
	@Test
	void theOrderIsEvictedOnlyAfterTheCommit() {
		orderService.get(ADMIN, order.getId());

		transaction.executeWithoutResult(status -> {
			orderService.changeStatus(ADMIN, order.getId(), OrderStatus.APPROVED);
			assertThat(redis.hasKey(key())).isTrue();
		});

		assertThat(redis.hasKey(key())).isFalse();
	}

	@Test
	void visibilityIsCheckedForACachedOrder() {
		orderService.get(ADMIN, order.getId());
		assertThat(redis.hasKey(key())).isTrue();
		Actor owner = new Actor("owner", Set.of(Role.CUSTOMER), order.getCustomer().getId(), null);
		Actor stranger = new Actor("stranger", Set.of(Role.CUSTOMER), OrderIds.newId(), null);

		assertThat(orderService.get(owner, order.getId()).id()).isEqualTo(order.getId());
		assertThatExceptionOfType(OrderNotFoundException.class)
			.isThrownBy(() -> orderService.get(stranger, order.getId()));
	}

	@Test
	void aMissingOrderIsNotCached() {
		String missingId = OrderIds.newId();

		assertThatExceptionOfType(OrderNotFoundException.class).isThrownBy(() -> orderService.get(ADMIN, missingId));

		assertThat(redis.hasKey("orderDetails::" + missingId)).isFalse();
	}

	private String key() {
		return "orderDetails::" + order.getId();
	}

}
