package io.github.rcanbinici.orders.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Who may see, create and change which order. The numbers are the HTTP statuses the API answers with. */
class OrderServiceAuthorizationTest {

	/** Callers, described by their relation to the order under test. */
	enum Caller {

		ADMIN, OWN_CUSTOMER, OTHER_CUSTOMER, SOLE_SELLER, ONE_OF_TWO_SELLERS, OTHER_SELLER, NO_ROLE

	}

	private final OrderRepository orders = mock();

	private final CustomerRepository customers = mock();

	private final ProductRepository products = mock();

	private final SellerRepository sellers = mock();

	private final IdempotentRequests idempotentRequests = mock();

	private final OrderService service = new OrderService(orders, new OrderDetailReader(orders), customers, products,
			sellers, mock(OrderEvents.class), idempotentRequests, mock(OrderMetrics.class), Clock.systemUTC());

	private final Customer customer = TestData.customer();

	private final Product product = TestData.product(null);

	private final Seller seller = TestData.seller();

	/** One row per caller and current status, one column per requested status. */
	@ParameterizedTest(name = "{0}, {1}")
	@CsvSource(useHeadersInDisplayName = false, delimiter = '|', textBlock = """
			# caller           | current     | created | approved | invoiced | processing | shipped | delivered | canceled | unavailable
			ADMIN              | CREATED     | 409     | 200      | 409      | 409        | 409     | 409       | 200      | 409
			ADMIN              | APPROVED    | 409     | 409      | 200      | 409        | 409     | 409       | 200      | 200
			ADMIN              | INVOICED    | 409     | 409      | 409      | 200        | 409     | 409       | 200      | 200
			ADMIN              | PROCESSING  | 409     | 409      | 409      | 409        | 200     | 409       | 200      | 200
			ADMIN              | SHIPPED     | 409     | 409      | 409      | 409        | 409     | 200       | 200      | 409
			ADMIN              | DELIVERED   | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			ADMIN              | CANCELED    | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			ADMIN              | UNAVAILABLE | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			OWN_CUSTOMER       | CREATED     | 409     | 403      | 409      | 409        | 409     | 409       | 200      | 409
			OWN_CUSTOMER       | APPROVED    | 409     | 409      | 403      | 409        | 409     | 409       | 200      | 403
			OWN_CUSTOMER       | INVOICED    | 409     | 409      | 409      | 403        | 409     | 409       | 200      | 403
			OWN_CUSTOMER       | PROCESSING  | 409     | 409      | 409      | 409        | 403     | 409       | 200      | 403
			OWN_CUSTOMER       | SHIPPED     | 409     | 409      | 409      | 409        | 409     | 403       | 403      | 409
			OWN_CUSTOMER       | DELIVERED   | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			OWN_CUSTOMER       | CANCELED    | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			OWN_CUSTOMER       | UNAVAILABLE | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			SOLE_SELLER        | CREATED     | 409     | 403      | 409      | 409        | 409     | 409       | 403      | 409
			SOLE_SELLER        | APPROVED    | 409     | 409      | 200      | 409        | 409     | 409       | 403      | 200
			SOLE_SELLER        | INVOICED    | 409     | 409      | 409      | 200        | 409     | 409       | 403      | 200
			SOLE_SELLER        | PROCESSING  | 409     | 409      | 409      | 409        | 200     | 409       | 403      | 200
			SOLE_SELLER        | SHIPPED     | 409     | 409      | 409      | 409        | 409     | 403       | 403      | 409
			SOLE_SELLER        | DELIVERED   | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			SOLE_SELLER        | CANCELED    | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			SOLE_SELLER        | UNAVAILABLE | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			ONE_OF_TWO_SELLERS | CREATED     | 409     | 403      | 409      | 409        | 409     | 409       | 403      | 409
			ONE_OF_TWO_SELLERS | APPROVED    | 409     | 409      | 403      | 409        | 409     | 409       | 403      | 403
			ONE_OF_TWO_SELLERS | INVOICED    | 409     | 409      | 409      | 403        | 409     | 409       | 403      | 403
			ONE_OF_TWO_SELLERS | PROCESSING  | 409     | 409      | 409      | 409        | 403     | 409       | 403      | 403
			ONE_OF_TWO_SELLERS | SHIPPED     | 409     | 409      | 409      | 409        | 409     | 403       | 403      | 409
			ONE_OF_TWO_SELLERS | DELIVERED   | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			ONE_OF_TWO_SELLERS | CANCELED    | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			ONE_OF_TWO_SELLERS | UNAVAILABLE | 409     | 409      | 409      | 409        | 409     | 409       | 409      | 409
			""")
	void changeStatusOfAVisibleOrder(Caller caller, OrderStatus current, int created, int approved, int invoiced,
			int processing, int shipped, int delivered, int canceled, int unavailable) {
		assertChange(caller, current, OrderStatus.CREATED, created);
		assertChange(caller, current, OrderStatus.APPROVED, approved);
		assertChange(caller, current, OrderStatus.INVOICED, invoiced);
		assertChange(caller, current, OrderStatus.PROCESSING, processing);
		assertChange(caller, current, OrderStatus.SHIPPED, shipped);
		assertChange(caller, current, OrderStatus.DELIVERED, delivered);
		assertChange(caller, current, OrderStatus.CANCELED, canceled);
		assertChange(caller, current, OrderStatus.UNAVAILABLE, unavailable);
	}

	@ParameterizedTest
	@EnumSource(names = { "OTHER_CUSTOMER", "OTHER_SELLER", "NO_ROLE" })
	void everyStatusChangeOfAnInvisibleOrderIsNotFound(Caller caller) {
		for (OrderStatus current : OrderStatus.values()) {
			for (OrderStatus requested : OrderStatus.values()) {
				assertChange(caller, current, requested, 404);
			}
		}
	}

	@ParameterizedTest
	@CsvSource({ "ADMIN, 200", "OWN_CUSTOMER, 200", "OTHER_CUSTOMER, 404", "SOLE_SELLER, 200",
			"ONE_OF_TWO_SELLERS, 200", "OTHER_SELLER, 404", "NO_ROLE, 404" })
	void get(Caller caller, int expected) {
		Order order = storedOrder(caller, OrderStatus.CREATED);

		assertThat(statusOf(() -> service.get(actor(caller), order.getId()))).isEqualTo(expected);
	}

	/** The order comes from the database for a status change, but may come from the cache for a read. */
	@ParameterizedTest
	@EnumSource
	void theVisibilityRuleIsTheSameForAnOrderAndItsDetail(Caller caller) {
		Order order = storedOrder(caller, OrderStatus.CREATED);
		Order withoutLines = TestData.order(customer);

		assertThat(OrderAccess.canSee(actor(caller), OrderDetail.from(order)))
			.isEqualTo(OrderAccess.canSee(actor(caller), order));
		assertThat(OrderAccess.canSee(actor(caller), OrderDetail.from(withoutLines)))
			.isEqualTo(OrderAccess.canSee(actor(caller), withoutLines));
	}

	@Test
	void anInvisibleOrderIsReportedLikeAMissingOne() {
		Order order = storedOrder(Caller.OTHER_CUSTOMER, OrderStatus.CREATED);
		Actor stranger = actor(Caller.OTHER_CUSTOMER);
		String missingId = OrderIds.newId();

		assertThatExceptionOfType(OrderNotFoundException.class).isThrownBy(() -> service.get(stranger, order.getId()))
			.withMessage("Order '%s' does not exist", order.getId());
		assertThatExceptionOfType(OrderNotFoundException.class).isThrownBy(() -> service.get(stranger, missingId))
			.withMessage("Order '%s' does not exist", missingId);
	}

	/** The Olist data has orders without lines. */
	@Test
	void anOrderWithoutLinesBelongsToNoSeller() {
		Order order = TestData.order(customer);
		given(orders.findById(order.getId())).willReturn(Optional.of(order));

		assertThat(statusOf(() -> service.get(actor(Caller.SOLE_SELLER), order.getId()))).isEqualTo(404);
	}

	@Test
	void aCallerWithTwoRolesHasTheRightsOfBoth() {
		Actor both = new Actor("user", Set.of(Role.CUSTOMER, Role.SELLER), customer.getId(), seller.getId());
		Order bought = storedOrder(Caller.OTHER_SELLER, OrderStatus.APPROVED);
		Order sold = TestData.order(TestData.customer());
		addLine(sold, seller);
		given(orders.findById(sold.getId())).willReturn(Optional.of(sold));

		assertThat(statusOf(() -> service.get(both, bought.getId()))).isEqualTo(200);
		assertThat(statusOf(() -> service.get(both, sold.getId()))).isEqualTo(200);
		assertThat(statusOf(() -> service.changeStatus(both, bought.getId(), OrderStatus.CANCELED))).isEqualTo(200);
		assertThat(statusOf(() -> service.changeStatus(both, sold.getId(), OrderStatus.CANCELED))).isEqualTo(403);
	}

	@ParameterizedTest
	@CsvSource({ "ADMIN, 200", "OWN_CUSTOMER, 200", "OTHER_CUSTOMER, 403", "SOLE_SELLER, 403", "NO_ROLE, 403" })
	void create(Caller caller, int expected) {
		given(customers.findById(customer.getId())).willReturn(Optional.of(customer));
		given(products.findAllById(any())).willReturn(List.of(product));
		given(sellers.findAllById(any())).willReturn(List.of(seller));
		given(orders.save(any())).will(returnsFirstArg());
		CreateOrderCommand command = new CreateOrderCommand(customer.getId(), null,
				List.of(new CreateOrderCommand.Line(product.getId(), seller.getId(), TestData.money("10.00"),
						TestData.money("2.50"), null)),
				List.of(new CreateOrderCommand.Payment(PaymentType.VOUCHER, 1, TestData.money("12.50"))));

		assertThat(statusOf(() -> service.create(actor(caller), command))).isEqualTo(expected);

		if (expected == 403) {
			then(customers).shouldHaveNoInteractions();
			then(orders).shouldHaveNoInteractions();
		}
	}

	@Test
	void aForbiddenCreateDoesNotTouchTheIdempotencyKey() {
		CreateOrderCommand command = new CreateOrderCommand(customer.getId(), null, List.of(), List.of());

		assertThat(statusOf(() -> service.create(actor(Caller.OTHER_CUSTOMER), command, "key"))).isEqualTo(403);

		then(idempotentRequests).shouldHaveNoInteractions();
	}

	@Test
	void aCustomerOrSellerWithoutAnIdCannotExist() {
		assertThatIllegalArgumentException().isThrownBy(() -> new Actor("user", Set.of(Role.CUSTOMER), null, "s"));
		assertThatIllegalArgumentException().isThrownBy(() -> new Actor("user", Set.of(Role.SELLER), "c", null));
	}

	private void assertChange(Caller caller, OrderStatus current, OrderStatus requested, int expected) {
		Order order = storedOrder(caller, current);

		int status = statusOf(() -> service.changeStatus(actor(caller), order.getId(), requested));

		assertThat(status).as("%s: %s -> %s", caller, current, requested).isEqualTo(expected);
		assertThat(order.getStatus()).isEqualTo(expected == 200 ? requested : current);
	}

	/** An order of {@link #customer}. Its lines fit the caller: {@link #seller} sells all, some or none of them. */
	private Order storedOrder(Caller caller, OrderStatus status) {
		Order order = new Order(OrderIds.newId(), customer, status, TestData.PURCHASED_AT, TestData.ADDRESS);
		addLine(order, caller == Caller.OTHER_SELLER ? TestData.seller() : seller);
		addLine(order, caller == Caller.SOLE_SELLER ? seller : TestData.seller());
		given(orders.findById(order.getId())).willReturn(Optional.of(order));
		return order;
	}

	private void addLine(Order order, Seller lineSeller) {
		order.addLine(product, lineSeller, null, TestData.money("10.00"), TestData.money("2.50"));
	}

	private Actor actor(Caller caller) {
		return switch (caller) {
			case ADMIN -> new Actor("user", Set.of(Role.ADMIN), null, null);
			case OWN_CUSTOMER -> new Actor("user", Set.of(Role.CUSTOMER), customer.getId(), null);
			case OTHER_CUSTOMER -> new Actor("user", Set.of(Role.CUSTOMER), OrderIds.newId(), null);
			case SOLE_SELLER, ONE_OF_TWO_SELLERS, OTHER_SELLER ->
				new Actor("user", Set.of(Role.SELLER), null, seller.getId());
			// The ids alone give no rights; only the roles do.
			case NO_ROLE -> new Actor("user", Set.of(), customer.getId(), seller.getId());
		};
	}

	private static int statusOf(Runnable call) {
		try {
			call.run();
			return 200;
		}
		catch (OrderNotFoundException ex) {
			return 404;
		}
		catch (StatusChangeNotPermittedException | OrderCreationNotPermittedException ex) {
			return 403;
		}
		catch (IllegalStatusTransitionException ex) {
			return 409;
		}
	}

}
