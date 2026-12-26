package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException.UnknownReference;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderLineTotals;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import io.github.rcanbinici.orders.shared.Address;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Maps entities to response records inside the transaction, because lazy associations cannot load after it. */
@Service
public class OrderService {

	private final OrderRepository orders;

	private final OrderDetailReader orderDetails;

	private final CustomerRepository customers;

	private final ProductRepository products;

	private final SellerRepository sellers;

	private final OrderEvents events;

	private final IdempotentRequests idempotentRequests;

	private final OrderMetrics metrics;

	private final Clock clock;

	public OrderService(OrderRepository orders, OrderDetailReader orderDetails, CustomerRepository customers,
			ProductRepository products, SellerRepository sellers, OrderEvents events,
			IdempotentRequests idempotentRequests, OrderMetrics metrics, Clock clock) {
		this.orders = orders;
		this.orderDetails = orderDetails;
		this.customers = customers;
		this.products = products;
		this.sellers = sellers;
		this.events = events;
		this.idempotentRequests = idempotentRequests;
		this.metrics = metrics;
		this.clock = clock;
	}

	@Transactional
	public OrderDetail create(Actor actor, CreateOrderCommand command) {
		requireCreationPermitted(actor, command);
		return createOrder(OrderIds.newId(), command);
	}

	/**
	 * Creates the order only once, however often the caller repeats the request with the same key. A repetition gets
	 * the order as it is now, from the database, because the cache can be out of date.
	 */
	@Transactional
	public OrderCreation create(Actor actor, CreateOrderCommand command, String idempotencyKey) {
		requireCreationPermitted(actor, command);
		String newOrderId = OrderIds.newId();
		// Before the references, the payment total and the delivery address are checked: a changed request with a used
		// key is reported as that, even if one of those is wrong too.
		Optional<String> existingOrderId = idempotentRequests.claim(actor.userId(), idempotencyKey, command,
				newOrderId);
		if (existingOrderId.isPresent()) {
			// The caller may see it: the same request has the same customer, for whom they may create orders.
			Order existing = orders.findById(existingOrderId.get()).orElseThrow();
			metrics.replayed();
			return new OrderCreation(OrderDetail.from(existing), true);
		}
		return new OrderCreation(createOrder(newOrderId, command), false);
	}

	private OrderDetail createOrder(String orderId, CreateOrderCommand command) {
		Set<String> productIds = distinct(command.lines(), CreateOrderCommand.Line::productId);
		Set<String> sellerIds = distinct(command.lines(), CreateOrderCommand.Line::sellerId);
		Customer customer = customers.findById(command.customerId()).orElse(null);
		Map<String, Product> productsById = byId(products.findAllById(productIds), Product::getId);
		Map<String, Seller> sellersById = byId(sellers.findAllById(sellerIds), Seller::getId);

		List<UnknownReference> unknown = new ArrayList<>();
		if (customer == null) {
			unknown.add(new UnknownReference("customer", command.customerId()));
		}
		addMissing(unknown, "product", productIds, productsById);
		addMissing(unknown, "seller", sellerIds, sellersById);
		if (!unknown.isEmpty()) {
			throw new UnknownReferenceException(unknown);
		}
		requirePaymentsToMatchLines(command);

		Order order = new Order(orderId, customer, OrderStatus.CREATED, clock.instant(),
				deliveryAddress(command.deliveryAddress(), customer));
		for (CreateOrderCommand.Line line : command.lines()) {
			order.addLine(productsById.get(line.productId()), sellersById.get(line.sellerId()),
					toDatabasePrecision(line.shippingLimitAt()), money(line.price()), money(line.freightValue()));
		}
		for (CreateOrderCommand.Payment payment : command.payments()) {
			order.addPayment(payment.type(), payment.installments(), money(payment.amount()));
		}
		Order saved = orders.save(order);
		orders.flush();
		events.created(saved);
		metrics.placed();
		return OrderDetail.from(saved);
	}

	/**
	 * The cache is shared by all callers, so every request checks whether this one may see the order. There is no
	 * transaction here: an order from the cache should not need a database connection.
	 */
	public OrderDetail get(Actor actor, String orderId) {
		OrderDetail order = orderDetails.read(orderId);
		if (!OrderAccess.canSee(actor, order)) {
			throw new OrderNotFoundException(orderId);
		}
		return order;
	}

	@Transactional(readOnly = true)
	public Page<OrderSummary> list(Actor actor, OrderFilter filter, Pageable pageable) {
		Specification<Order> condition = OrderSpecifications.matching(filter).and(OrderAccess.visibleTo(actor));
		List<Order> page = orders.findAll(OrderSpecifications.onPage(condition, pageable), pageable.getSort());
		return PageableExecutionUtils.getPage(summaries(page), pageable, () -> orders.count(condition));
	}

	/** A change nobody could make now is illegal; one that only this caller cannot make is not permitted. */
	@CacheEvict(cacheNames = OrderDetailReader.CACHE, key = "#orderId")
	@Transactional
	public OrderDetail changeStatus(Actor actor, String orderId, OrderStatus newStatus) {
		Order order = findVisible(actor, orderId);
		order.requireChangeAllowed(newStatus);
		if (!OrderAccess.canChangeStatus(actor, order, newStatus)) {
			throw new StatusChangeNotPermittedException(order.getStatus(), newStatus);
		}
		OrderStatus previousStatus = order.getStatus();
		Instant changedAt = clock.instant();
		order.changeStatus(newStatus, changedAt);
		// The update increases the version, which the event needs. It also locks the row until the commit, so the events
		// of one order get their outbox ids in the order of its versions.
		orders.flush();
		events.statusChanged(order, previousStatus, changedAt);
		metrics.statusChanged(newStatus);
		return OrderDetail.from(order);
	}

	/** One query for the lines of all orders, instead of one for each. */
	private List<OrderSummary> summaries(List<Order> page) {
		if (page.isEmpty()) {
			return List.of();
		}
		Map<String, OrderLineTotals> totals = byId(orders.findLineTotals(page.stream().map(Order::getId).toList()),
				OrderLineTotals::orderId);
		return page.stream()
			.map(order -> OrderSummary.from(order,
					totals.getOrDefault(order.getId(), new OrderLineTotals(order.getId(), 0, Money.ZERO))))
			.toList();
	}

	/** An order the actor may not see is reported exactly like one that does not exist. */
	private Order findVisible(Actor actor, String orderId) {
		return orders.findById(orderId)
			.filter(order -> OrderAccess.canSee(actor, order))
			.orElseThrow(() -> new OrderNotFoundException(orderId));
	}

	private static void requireCreationPermitted(Actor actor, CreateOrderCommand command) {
		if (!OrderAccess.canCreateFor(actor, command.customerId())) {
			throw new OrderCreationNotPermittedException(command.customerId());
		}
	}

	private static void requirePaymentsToMatchLines(CreateOrderCommand command) {
		BigDecimal orderTotal = money(command.lines()
			.stream()
			.map(line -> line.price().add(line.freightValue()))
			.reduce(BigDecimal.ZERO, BigDecimal::add));
		BigDecimal paymentsTotal = money(command.payments()
			.stream()
			.map(CreateOrderCommand.Payment::amount)
			.reduce(BigDecimal.ZERO, BigDecimal::add));
		if (orderTotal.compareTo(paymentsTotal) != 0) {
			throw new PaymentTotalMismatchException(orderTotal, paymentsTotal);
		}
	}

	private static Address deliveryAddress(Address requested, Customer customer) {
		if (requested != null) {
			return requested;
		}
		Address address = customer.getAddress();
		if (address == null || address.zipCodePrefix() == null || address.city() == null || address.state() == null) {
			throw new DeliveryAddressRequiredException(customer.getId());
		}
		return address;
	}

	// The same scale as the numeric(12,2) columns, so a create response equals a later read. The API has
	// already rejected more than two fraction digits, so rounding here would be a bug.
	static BigDecimal money(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.UNNECESSARY);
	}

	static Instant toDatabasePrecision(Instant instant) {
		return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
	}

	private static Set<String> distinct(List<CreateOrderCommand.Line> lines,
			Function<CreateOrderCommand.Line, String> id) {
		return lines.stream().map(id).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private static <T> Map<String, T> byId(List<T> entities, Function<T, String> id) {
		return entities.stream().collect(Collectors.toMap(id, Function.identity()));
	}

	private static void addMissing(List<UnknownReference> unknown, String type, Set<String> ids,
			Map<String, ?> found) {
		ids.stream().filter(id -> !found.containsKey(id)).forEach(id -> unknown.add(new UnknownReference(type, id)));
	}

}
