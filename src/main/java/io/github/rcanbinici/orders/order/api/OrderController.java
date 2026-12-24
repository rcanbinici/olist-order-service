package io.github.rcanbinici.orders.order.api;

import java.net.URI;
import java.time.Instant;

import io.github.rcanbinici.orders.order.application.OrderDetail;
import io.github.rcanbinici.orders.order.application.OrderFilter;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.OrderSummary;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders")
@SecuredApi
class OrderController {

	private static final String SORT_PROPERTY = "purchasedAt";

	private final OrderService orderService;

	OrderController(OrderService orderService) {
		this.orderService = orderService;
	}

	@InitBinder
	void registerEditors(WebDataBinder binder) {
		binder.registerCustomEditor(OrderStatus.class, new OrderStatusEditor());
	}

	@PostMapping
	@Operation(summary = "Create an order with its lines and payments")
	@ApiResponse(responseCode = "201", description = "Order created")
	@BadRequestResponse
	@UnprocessableResponse
	ResponseEntity<OrderDetail> create(JwtAuthenticationToken caller,
			@Valid @RequestBody CreateOrderRequest request) {
		OrderDetail order = orderService.create(Actors.from(caller), request.toCommand());
		return ResponseEntity.created(URI.create("/api/orders/" + order.id())).body(order);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Get one order")
	@ApiResponse(responseCode = "200", description = "The order")
	@BadRequestResponse
	@NotFoundResponse
	OrderDetail get(JwtAuthenticationToken caller,
			@PathVariable @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String id) {
		return orderService.get(Actors.from(caller), id);
	}

	@GetMapping
	@Operation(summary = "List orders",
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
	@Operation(summary = "Move an order to its next status")
	@ApiResponse(responseCode = "200", description = "The changed order")
	@BadRequestResponse
	@NotFoundResponse
	@ConflictResponse
	OrderDetail changeStatus(JwtAuthenticationToken caller,
			@PathVariable @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String id,
			@Valid @RequestBody StatusChangeRequest request) {
		return orderService.changeStatus(Actors.from(caller), id, request.status());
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
