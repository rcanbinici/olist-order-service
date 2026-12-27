package io.github.rcanbinici.orders.order.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.containers.GenericContainer;

/** Stops Redis while the application is running, so no other test may use this context. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class OrderCacheOutageIT {

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	@Autowired
	private OrderService orderService;

	@Autowired
	private OrderRepository orders;

	@Autowired
	private CustomerRepository customers;

	@Autowired
	private GenericContainer<?> redisContainer;

	@Autowired
	private HealthEndpoint health;

	@Test
	void ordersAreReadAndChangedWithoutRedis() {
		Order order = orders.save(TestData.order(customers.save(TestData.customer())));
		orderService.get(ADMIN, order.getId());

		redisContainer.stop();

		assertThat(orderService.get(ADMIN, order.getId()).status()).isEqualTo(OrderStatus.CREATED);
		assertThat(orderService.changeStatus(ADMIN, order.getId(), OrderStatus.APPROVED).status())
			.isEqualTo(OrderStatus.APPROVED);
		assertThat(health.healthForPath("readiness").getStatus()).isEqualTo(Status.UP);

		// Once the lost connection is noticed, requests no longer wait for Redis.
		Instant start = Instant.now();
		for (int i = 0; i < 20; i++) {
			assertThat(orderService.get(ADMIN, order.getId()).status()).isEqualTo(OrderStatus.APPROVED);
		}
		assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(4));
	}

}
