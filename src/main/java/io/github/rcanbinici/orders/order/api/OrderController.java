package io.github.rcanbinici.orders.order.api;

import java.net.URI;
import java.time.Instant;

import io.github.rcanbinici.orders.order.application.OrderCreation;
import io.github.rcanbinici.orders.order.application.OrderDetail;
import io.github.rcanbinici.orders.order.application.OrderFilter;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.OrderSummary;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders")
@SecuredApi
class OrderController {

	private static final String SORT_PROPERTY = "purchasedAt";

	private static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

	private final OrderService orderService;

	OrderController(OrderService orderService) {
		this.orderService = orderService;
	}

	@InitBinder
	void registerEditors(WebDataBinder binder) {
		binder.registerCustomEditor(OrderStatus.class, new OrderStatusEditor());
	}

	@PostMapping
	@Operation(operationId = "create", summary = "Create an order with its lines and payments")
	@ApiResponse(responseCode = "201",
			description = "Order created, now or by an earlier request with the same Idempotency-Key",
			headers = @Header(name = IDEMPOTENT_REPLAYED,
					description = "Only present, with the value true, if an earlier request created the order. The body "
							+ "is then the current state of the order, not a copy of the first response.",
					schema = @Schema(type = "boolean")))
	@BadRequestResponse
	@UnprocessableResponse
	ResponseEntity<OrderDetail> create(JwtAuthenticationToken caller,
			@Parameter(description = IdempotencyKey.DESCRIPTION) @RequestHeader(name = IdempotencyKey.HEADER,
					required = false) @Pattern(regexp = IdempotencyKey.PATTERN,
							message = IdempotencyKey.MESSAGE) String idempotencyKey,
			@Valid @RequestBody CreateOrderRequest request) {
		if (idempotencyKey == null) {
			OrderDetail order = orderService.create(Actors.from(caller), request.toCommand());
			return created(order).body(order);
		}
		OrderCreation creation = orderService.create(Actors.from(caller), request.toCommand(), idempotencyKey);
		ResponseEntity.BodyBuilder response = created(creation.order());
		if (creation.replayed()) {
			response.header(IDEMPOTENT_REPLAYED, "true");
		}
		return response.body(creation.order());
	}

	@GetMapping("/{id}")
	@Operation(operationId = "get", summary = "Get one order")
	@ApiResponse(responseCode = "200", description = "The order")
	@BadRequestResponse
	@NotFoundResponse
	OrderDetail get(JwtAuthenticationToken caller,
			@PathVariable @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String id) {
		return orderService.get(Actors.from(caller), id);
	}

	@GetMapping
	@Operation(operationId = "list", summary = "List orders",
			description = "Lists only orders the caller may see. Filters are combined with AND. "
					+ "Orders can be sorted only by purchasedAt, newest first by default.")
	@ApiResponse(responseCode = "200", description = "One page of orders")
	@BadRequestResponse
	Page<OrderSummary> list(JwtAuthenticationToken caller, @RequestParam(required = false) OrderStatus status,
			@RequestParam(required = false) @Pattern(regexp = OlistId.PATTERN,
					message = OlistId.MESSAGE) String customerId,
			@RequestParam(required = false) @StorableInstant Instant purchasedFrom,
			@RequestParam(required = false) @StorableInstant Instant purchasedTo,
			@ParameterObject Pageable pageable) {
		if (purchasedFrom != null && purchasedTo != null && purchasedFrom.isAfter(purchasedTo)) {
			throw new InvalidParameterException("purchasedFrom must not be after purchasedTo");
		}
		return orderService.list(Actors.from(caller),
				new OrderFilter(status, customerId, purchasedFrom, purchasedTo), withStableSort(pageable));
	}

	@PostMapping("/{id}/status-changes")
	@Operation(operationId = "changeStatus", summary = "Move an order to its next status")
	@ApiResponse(responseCode = "200", description = "The changed order")
	@BadRequestResponse
	@NotFoundResponse
	@ConflictResponse
	OrderDetail changeStatus(JwtAuthenticationToken caller,
			@PathVariable @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String id,
			@Valid @RequestBody StatusChangeRequest request) {
		return orderService.changeStatus(Actors.from(caller), id, request.status());
	}

	private static ResponseEntity.BodyBuilder created(OrderDetail order) {
		return ResponseEntity.created(URI.create("/api/orders/" + order.id()));
	}

	/** Adds the id as a second sort key, so orders with the same purchase time keep their place between pages. */
	private static Pageable withStableSort(Pageable pageable) {
		if (pageable.getOffset() > Integer.MAX_VALUE) {
			throw new InvalidParameterException("page is too large");
		}
		Sort.Direction direction = Sort.Direction.DESC;
		for (Sort.Order order : pageable.getSort()) {
			if (!order.getProperty().equals(SORT_PROPERTY)) {
				throw new InvalidParameterException("Orders can be sorted only by " + SORT_PROPERTY);
			}
			direction = order.getDirection();
		}
		return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
				Sort.by(direction, SORT_PROPERTY, "id"));
	}

}
