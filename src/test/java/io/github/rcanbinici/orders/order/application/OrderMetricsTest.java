package io.github.rcanbinici.orders.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.application.IdempotencyKeys.StoredKey;
import io.github.rcanbinici.orders.order.domain.IllegalStatusTransitionException;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

/** Which request moves which counter. Every test checks all counters, so none of them may move by accident. */
class OrderMetricsTest {

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	private static final String KEY = "key";

	private final MeterRegistry meters = new SimpleMeterRegistry();

	private final OrderMetrics metrics = new OrderMetrics(meters);

	private final OrderRepository orders = mock();

	private final CustomerRepository customers = mock();

	private final ProductRepository products = mock();

	private final SellerRepository sellers = mock();

	private final IdempotencyKeys keys = mock();

	private final OrderService service = new OrderService(orders, new OrderDetailReader(orders), customers, products,
			sellers, mock(OrderEvents.class),
			new IdempotentRequests(keys, new IdempotencyProperties(Duration.ofHours(24), null), metrics,
					Clock.systemUTC()),
			metrics, Clock.systemUTC());

	private final Customer customer = TestData.customer();

	private final Product product = TestData.product(null);

	private final Seller seller = TestData.seller();

	private final Order order = TestData.order(customer);

	@BeforeEach
	void storeReferences() {
		given(customers.findById(customer.getId())).willReturn(Optional.of(customer));
		given(products.findAllById(any())).willReturn(List.of(product));
		given(sellers.findAllById(any())).willReturn(List.of(seller));
		given(orders.save(any())).will(returnsFirstArg());
		given(orders.findById(order.getId())).willReturn(Optional.of(order));
	}

	@Test
	void everyCounterIsThereFromTheStart() {
		assertThat(counts()).containsOnlyKeys("orders.placed", "orders.idempotency.replays",
				"orders.idempotency.key.reuses", "approved", "invoiced", "processing", "shipped", "delivered",
				"canceled", "unavailable");
		assertCounted(Map.of());
	}

	@Test
	void aNewOrder() {
		service.create(ADMIN, command("12.50"));

		assertCounted(Map.of("orders.placed", 1.0));
	}

	@Test
	void aNewOrderWithAKey() {
		given(keys.tryInsert(any(), any(), any(), any(), any())).willReturn(true);

		service.create(ADMIN, command("12.50"), KEY);

		assertCounted(Map.of("orders.placed", 1.0));
	}

	@Test
	void aStatusChange() {
		service.changeStatus(ADMIN, order.getId(), OrderStatus.APPROVED);

		assertCounted(Map.of("approved", 1.0));
	}

	@Test
	void aReplay() {
		storeKeyOf(command("12.50"));

		assertThat(service.create(ADMIN, command("12.50"), KEY).replayed()).isTrue();

		assertCounted(Map.of("orders.idempotency.replays", 1.0));
	}

	@Test
	void aReusedKey() {
		storeKeyOf(command("99.99"));

		assertThatExceptionOfType(IdempotencyKeyReusedException.class)
			.isThrownBy(() -> service.create(ADMIN, command("12.50"), KEY));

		assertCounted(Map.of("orders.idempotency.key.reuses", 1.0));
	}

	@Test
	void rejectedRequestsMoveNothing() {
		Actor stranger = new Actor("user", Set.of(Role.CUSTOMER), OrderIds.newId(), null);
		Actor owner = new Actor("user", Set.of(Role.CUSTOMER), customer.getId(), null);

		assertThatExceptionOfType(PaymentTotalMismatchException.class)
			.isThrownBy(() -> service.create(ADMIN, command("99.99")));
		assertThatExceptionOfType(OrderCreationNotPermittedException.class)
			.isThrownBy(() -> service.create(stranger, command("12.50")));
		assertThatExceptionOfType(IllegalStatusTransitionException.class)
			.isThrownBy(() -> service.changeStatus(ADMIN, order.getId(), OrderStatus.DELIVERED));
		assertThatExceptionOfType(StatusChangeNotPermittedException.class)
			.isThrownBy(() -> service.changeStatus(owner, order.getId(), OrderStatus.APPROVED));
		assertThatExceptionOfType(OrderNotFoundException.class)
			.isThrownBy(() -> service.changeStatus(stranger, order.getId(), OrderStatus.CANCELED));

		assertCounted(Map.of());
	}

	@Test
	void aChangeCountsOnlyAfterTheCommit() {
		TransactionSynchronizationManager.initSynchronization();
		try {
			service.changeStatus(ADMIN, order.getId(), OrderStatus.APPROVED);
			assertCounted(Map.of());

			TransactionSynchronizationUtils.triggerAfterCommit();
			assertCounted(Map.of("approved", 1.0));
		}
		finally {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private void storeKeyOf(CreateOrderCommand command) {
		given(keys.find(ADMIN.userId(), KEY))
			.willReturn(Optional.of(new StoredKey(RequestFingerprint.of(command), order.getId())));
	}

	private void assertCounted(Map<String, Double> expected) {
		Map<String, Double> moved = counts();
		moved.values().removeIf(count -> count == 0);
		assertThat(moved).isEqualTo(expected);
	}

	/** All counters by name; the status changes by their status. */
	private Map<String, Double> counts() {
		Map<String, Double> counts = new HashMap<>();
		meters.forEachMeter(meter -> {
			if (meter instanceof Counter counter) {
				String status = meter.getId().getTag("status");
				counts.put(status != null ? status : meter.getId().getName(), counter.count());
			}
		});
		return counts;
	}

	private CreateOrderCommand command(String paid) {
		return new CreateOrderCommand(customer.getId(), null,
				List.of(new CreateOrderCommand.Line(product.getId(), seller.getId(), TestData.money("10.00"),
						TestData.money("2.50"), null)),
				List.of(new CreateOrderCommand.Payment(PaymentType.VOUCHER, 1, TestData.money(paid))));
	}

}
