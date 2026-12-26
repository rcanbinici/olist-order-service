package io.github.rcanbinici.orders.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.rcanbinici.orders.order.application.Actor;
import io.github.rcanbinici.orders.order.application.CreateOrderCommand;
import io.github.rcanbinici.orders.order.application.DeliveryAddressRequiredException;
import io.github.rcanbinici.orders.order.application.IdempotencyKeyReusedException;
import io.github.rcanbinici.orders.order.application.OrderCreation;
import io.github.rcanbinici.orders.order.application.OrderCreationNotPermittedException;
import io.github.rcanbinici.orders.order.application.OrderDetail;
import io.github.rcanbinici.orders.order.application.OrderFilter;
import io.github.rcanbinici.orders.order.application.OrderNotFoundException;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.OrderSummary;
import io.github.rcanbinici.orders.order.application.PaymentTotalMismatchException;
import io.github.rcanbinici.orders.order.application.Role;
import io.github.rcanbinici.orders.order.application.StatusChangeNotPermittedException;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException.UnknownReference;
import io.github.rcanbinici.orders.order.domain.IllegalStatusTransitionException;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.shared.Address;
import io.github.rcanbinici.orders.shared.security.SecurityConfiguration;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(OrderController.class)
@Import(SecurityConfiguration.class)
class OrderControllerTest {

	private static final String ORDER_ID = "a".repeat(32);

	private static final String CUSTOMER_ID = "b".repeat(32);

	private static final String PRODUCT_ID = "c".repeat(32);

	private static final String SELLER_ID = "d".repeat(32);

	private static final Instant PURCHASED_AT = Instant.parse("2018-03-01T10:15:30Z");

	private static final Actor CUSTOMER = new Actor("user", Set.of(Role.CUSTOMER), CUSTOMER_ID, null);

	private static final Actor ADMIN = new Actor("user", Set.of(Role.ADMIN), null, null);

	private static final String VALID_ORDER = """
			{
			  "customerId": "%s",
			  "deliveryAddress": {"zipCodePrefix": "01310", "city": "sao paulo", "state": "SP"},
			  "lines": [{"productId": "%s", "sellerId": "%s", "price": 10.50, "freightValue": 2.00,
			             "shippingLimitAt": "2018-03-05T00:00:00Z"}],
			  "payments": [{"type": "credit_card", "installments": 3, "amount": 12.50}]
			}
			""".formatted(CUSTOMER_ID, PRODUCT_ID, SELLER_ID);

	private final MockMvcTester mvc;

	@MockitoBean
	private OrderService orderService;

	@Autowired
	OrderControllerTest(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	@Test
	void createReturns201WithLocationAndDetail() {
		given(orderService.create(any(), any())).willReturn(detail(OrderStatus.CREATED));

		MvcTestResult result = create(VALID_ORDER);

		assertThat(result).hasStatus(HttpStatus.CREATED)
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
			.hasHeader("Location", "/api/orders/" + ORDER_ID);
		assertThat(result).bodyJson().isLenientlyEqualTo("""
				{
				  "id": "%s", "customerId": "%s", "status": "created", "purchasedAt": "2018-03-01T10:15:30Z",
				  "approvedAt": null, "deliveredToCarrierAt": null, "deliveredToCustomerAt": null,
				  "estimatedDeliveryAt": null,
				  "deliveryAddress": {"zipCodePrefix": "01310", "city": "sao paulo", "state": "SP"},
				  "lines": [{"lineNumber": 1, "productId": "%s", "productCategory": "health_beauty",
				             "sellerId": "%s", "price": 10.50, "freightValue": 2.00, "shippingLimitAt": null}],
				  "payments": [{"sequence": 1, "type": "credit_card", "installments": 3, "amount": 12.50}],
				  "itemsTotal": 10.50, "freightTotal": 2.00, "paymentsTotal": 12.50
				}
				""".formatted(ORDER_ID, CUSTOMER_ID, PRODUCT_ID, SELLER_ID));
		then(orderService).should()
			.create(CUSTOMER, new CreateOrderCommand(CUSTOMER_ID, new Address("01310", "sao paulo", "SP"),
					List.of(new CreateOrderCommand.Line(PRODUCT_ID, SELLER_ID, new BigDecimal("10.50"),
							new BigDecimal("2.00"), Instant.parse("2018-03-05T00:00:00Z"))),
					List.of(new CreateOrderCommand.Payment(PaymentType.CREDIT_CARD, 3, new BigDecimal("12.50")))));
	}

	@Test
	void createWithoutDeliveryAddressPassesNull() {
		given(orderService.create(any(), any())).willReturn(detail(OrderStatus.CREATED));

		assertThat(create(VALID_ORDER.replaceAll("\"deliveryAddress.*\n", ""))).hasStatus(HttpStatus.CREATED);

		ArgumentCaptor<CreateOrderCommand> command = ArgumentCaptor.captor();
		then(orderService).should().create(eq(CUSTOMER), command.capture());
		assertThat(command.getValue().deliveryAddress()).isNull();
	}

	/** Quotes have no special meaning, so they are part of the key. */
	@ParameterizedTest
	@MethodSource
	void createPassesTheIdempotencyKeyOn(String key) {
		given(orderService.create(any(), any(), any()))
			.willReturn(new OrderCreation(detail(OrderStatus.CREATED), false));

		MvcTestResult result = createWithKey(key);

		assertThat(result).hasStatus(HttpStatus.CREATED)
			.hasHeader("Location", "/api/orders/" + ORDER_ID)
			.doesNotContainHeader("Idempotent-Replayed");
		then(orderService).should().create(eq(CUSTOMER), any(), eq(key));
	}

	static List<String> createPassesTheIdempotencyKeyOn() {
		return List.of("a", "!~", "\"quoted\"", "8e03978e-40d5-43e8-bc93-6894a57f9324", "k".repeat(255));
	}

	@ParameterizedTest
	@MethodSource
	void createRejectsAnUnusableIdempotencyKey(String key) {
		assertValidationFailed(createWithKey(key), "Idempotency-Key");
		then(orderService).shouldHaveNoInteractions();
	}

	static List<String> createRejectsAnUnusableIdempotencyKey() {
		return List.of("", " ", "two words", "tab\there", "\u00e9", "k".repeat(256));
	}

	/** Spring Security rejects these characters before the validation sees them. */
	@ParameterizedTest
	@ValueSource(strings = { "line\n", "\u007f", "\u0085" })
	void createRejectsAnIdempotencyKeyWithControlCharacters(String key) {
		assertProblem(createWithKey(key), HttpStatus.BAD_REQUEST, "malformed-request");
		then(orderService).shouldHaveNoInteractions();
	}

	@Test
	void createReportsAnUnusableKeyTogetherWithInvalidFields() {
		MvcTestResult result = mvc.post()
			.uri("/api/orders")
			.with(customer())
			.header("Idempotency-Key", "two words")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}")
			.exchange();

		assertValidationFailed(result, "Idempotency-Key", "customerId", "lines", "payments");
	}

	@Test
	void aRepeatedCreateIsMarkedAsReplayed() {
		given(orderService.create(any(), any(), any()))
			.willReturn(new OrderCreation(detail(OrderStatus.APPROVED), true));

		MvcTestResult result = createWithKey("key");

		assertThat(result).hasStatus(HttpStatus.CREATED)
			.hasHeader("Location", "/api/orders/" + ORDER_ID)
			.hasHeader("Idempotent-Replayed", "true");
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("approved");
	}

	@Test
	void createWithAKeyOfADifferentRequestReturns422() {
		given(orderService.create(any(), any(), any())).willThrow(new IdempotencyKeyReusedException());

		assertProblem(createWithKey("key"), HttpStatus.UNPROCESSABLE_CONTENT, "idempotency-key-reused");
	}

	/** Each row replaces one part of a valid request and names the field that must be reported. */
	@ParameterizedTest(name = "{2}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
			"customerId": "b      | "customerId": "X           | customerId
			"productId": "c       | "productId": "-            | lines[0].productId
			"sellerId": "d        | "sellerId": "D             | lines[0].sellerId
			"01310"               | "1310"                     | deliveryAddress.zipCodePrefix
			"sao paulo"           | " "                        | deliveryAddress.city
			"sao paulo"           | "sao\\u0000paulo"          | deliveryAddress.city
			"SP"                  | "sp"                       | deliveryAddress.state
			"price": 10.50        | "price": -0.01             | lines[0].price
			"price": 10.50        | "price": 10.505            | lines[0].price
			"price": 10.50        | "price": 12345678901       | lines[0].price
			"freightValue": 2.00  | "freightValue": null       | lines[0].freightValue
			"2018-03-05T00:00:00Z"| "+999999-01-01T00:00:00Z"  | lines[0].shippingLimitAt
			"installments": 3     | "installments": 0          | payments[0].installments
			"amount": 12.50       | "amount": -1               | payments[0].amount
			"credit_card"         | "not_defined"              | payments[0].type
			""")
	void createReportsTheInvalidField(String valid, String invalid, String field) {
		assertThat(VALID_ORDER).contains(valid);

		MvcTestResult result = create(VALID_ORDER.replace(valid, invalid));

		assertValidationFailed(result, field);
		then(orderService).shouldHaveNoInteractions();
	}

	@Test
	void createReportsEveryMissingField() {
		assertValidationFailed(create("{}"), "customerId", "lines", "payments");
	}

	@Test
	void createRejectsTooFewAndTooManyItems() {
		String line = "{\"productId\": \"%s\", \"sellerId\": \"%s\", \"price\": 0, \"freightValue\": 0}"
			.formatted(PRODUCT_ID, SELLER_ID);
		String payment = "{\"type\": \"voucher\", \"installments\": 1, \"amount\": 0}";

		assertValidationFailed(create(orderWith("", "")), "lines", "payments");
		assertValidationFailed(create(orderWith(repeat(line, 51), repeat(payment, 31))), "lines", "payments");
	}

	@Test
	void createAcceptsTheMaximumNumberOfItems() {
		given(orderService.create(any(), any())).willReturn(detail(OrderStatus.CREATED));
		String line = "{\"productId\": \"%s\", \"sellerId\": \"%s\", \"price\": 0, \"freightValue\": 0}"
			.formatted(PRODUCT_ID, SELLER_ID);
		String payment = "{\"type\": \"voucher\", \"installments\": 1, \"amount\": 0}";

		assertThat(create(orderWith(repeat(line, 50), repeat(payment, 30)))).hasStatus(HttpStatus.CREATED);
	}

	/** The messages are English whatever the client asks for and whatever the default locale of the JVM is. */
	@Test
	void validationMessagesAreAlwaysEnglish() {
		MvcTestResult result = mvc.post()
			.uri("/api/orders")
			.with(customer())
			.header("Accept-Language", "tr")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}")
			.exchange();

		assertThat(result).bodyJson().extractingPath("$.errors[0].message").isEqualTo("must not be null");
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "{", "[]" })
	void createRejectsMalformedJson(String body) {
		assertProblem(create(body), HttpStatus.BAD_REQUEST, "malformed-request");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
			"credit_card"          | "cash"        | payments[0].type
			"credit_card"          | "CREDIT_CARD" | payments[0].type
			"credit_card"          | 0             | payments[0].type
			"2018-03-05T00:00:00Z" | "tomorrow"    | lines[0].shippingLimitAt
			10.50                  | "cheap"       | lines[0].price
			""")
	void createRejectsUnreadableValues(String valid, String invalid, String field) {
		MvcTestResult result = create(VALID_ORDER.replace(valid, invalid));

		assertProblem(result, HttpStatus.BAD_REQUEST, "malformed-request");
		assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("'" + field + "'");
	}

	@Test
	void createWithUnknownReferencesReturns422WithEveryId() {
		given(orderService.create(any(), any())).willThrow(new UnknownReferenceException(
				List.of(new UnknownReference("customer", CUSTOMER_ID), new UnknownReference("product", PRODUCT_ID))));

		MvcTestResult result = create(VALID_ORDER);

		assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "unknown-reference");
		assertThat(result).bodyJson()
			.extractingPath("$.unknownReferences")
			.isEqualTo(List.of(Map.of("type", "customer", "id", CUSTOMER_ID),
					Map.of("type", "product", "id", PRODUCT_ID)));
	}

	@Test
	void createWithWrongPaymentTotalReturns422WithBothTotals() {
		given(orderService.create(any(), any()))
			.willThrow(new PaymentTotalMismatchException(new BigDecimal("12.50"), new BigDecimal("12.49")));

		MvcTestResult result = create(VALID_ORDER);

		assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "payment-total-mismatch");
		assertThat(result).bodyJson().extractingPath("$.orderTotal").isEqualTo(12.50);
		assertThat(result).bodyJson().extractingPath("$.paymentsTotal").isEqualTo(12.49);
	}

	@Test
	void createWithoutAnyAddressReturns422() {
		given(orderService.create(any(), any())).willThrow(new DeliveryAddressRequiredException(CUSTOMER_ID));

		assertProblem(create(VALID_ORDER), HttpStatus.UNPROCESSABLE_CONTENT, "delivery-address-required");
	}

	@Test
	void getReturnsTheOrder() {
		given(orderService.get(CUSTOMER, ORDER_ID)).willReturn(detail(OrderStatus.SHIPPED));

		MvcTestResult result = mvc.get().uri("/api/orders/{id}", ORDER_ID).with(customer()).exchange();

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(ORDER_ID);
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("shipped");
	}

	@Test
	void getUnknownOrderReturns404() {
		given(orderService.get(CUSTOMER, ORDER_ID)).willThrow(new OrderNotFoundException(ORDER_ID));

		assertProblem(mvc.get().uri("/api/orders/{id}", ORDER_ID).with(customer()).exchange(), HttpStatus.NOT_FOUND,
				"order-not-found");
	}

	@Test
	void getWithMalformedIdReturns400() {
		assertValidationFailed(mvc.get().uri("/api/orders/123").with(customer()).exchange(), "id");
	}

	@Test
	void listReturnsAPageInTheStableFormat() {
		Pageable pageable = PageRequest.of(1, 2);
		OrderSummary summary = new OrderSummary(ORDER_ID, CUSTOMER_ID, OrderStatus.CANCELED, PURCHASED_AT, 2,
				new BigDecimal("12.50"));
		given(orderService.list(any(), any(), any())).willReturn(new PageImpl<>(List.of(summary), pageable, 3));

		MvcTestResult result = list("page=1&size=2");

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().isStrictlyEqualTo("""
				{
				  "content": [{"id": "%s", "customerId": "%s", "status": "canceled",
				               "purchasedAt": "2018-03-01T10:15:30Z", "lineCount": 2, "total": 12.50}],
				  "page": {"size": 2, "number": 1, "totalElements": 3, "totalPages": 2}
				}
				""".formatted(ORDER_ID, CUSTOMER_ID));
	}

	@Test
	void listWithoutParametersUsesTheDefaults() {
		assertListCalledWith("", new OrderFilter(null, null, null, null),
				PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "purchasedAt", "id")));
	}

	@Test
	void listPassesFiltersPagingAndSortOn() {
		assertListCalledWith(
				"status=shipped&customerId=" + CUSTOMER_ID
						+ "&purchasedFrom=2018-01-01T00:00:00Z&purchasedTo=2018-02-01T00:00:00Z"
						+ "&page=3&size=500&sort=purchasedAt,asc",
				new OrderFilter(OrderStatus.SHIPPED, CUSTOMER_ID, Instant.parse("2018-01-01T00:00:00Z"),
						Instant.parse("2018-02-01T00:00:00Z")),
				PageRequest.of(3, 100, Sort.by(Sort.Direction.ASC, "purchasedAt", "id")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "sort=price", "sort=purchasedAt&sort=price", "status=lost", "status=SHIPPED",
			"purchasedFrom=yesterday", "purchasedTo=2018", "page=2147483647",
			"purchasedFrom=2018-02-01T00:00:00Z&purchasedTo=2018-01-01T00:00:00Z" })
	void listRejectsUnusableParameters(String query) {
		assertProblem(list(query), HttpStatus.BAD_REQUEST, "invalid-parameter");
		then(orderService).shouldHaveNoInteractions();
	}

	@Test
	void listReportsEveryInvalidParameter() {
		assertValidationFailed(list("customerId=123&purchasedTo=%2B999999-01-01T00:00:00Z"), "customerId",
				"purchasedTo");
	}

	@Test
	void changeStatusReturnsTheOrder() {
		given(orderService.changeStatus(ADMIN, ORDER_ID, OrderStatus.SHIPPED)).willReturn(detail(OrderStatus.SHIPPED));

		MvcTestResult result = changeStatus(ORDER_ID, "{\"status\": \"shipped\"}");

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("shipped");
	}

	@Test
	void changeStatusOfUnknownOrderReturns404() {
		given(orderService.changeStatus(any(), any(), any())).willThrow(new OrderNotFoundException(ORDER_ID));

		assertProblem(changeStatus(ORDER_ID, "{\"status\": \"shipped\"}"), HttpStatus.NOT_FOUND, "order-not-found");
	}

	@Test
	void illegalTransitionReturns409WithTheStatuses() {
		given(orderService.changeStatus(any(), any(), any()))
			.willThrow(new IllegalStatusTransitionException(OrderStatus.APPROVED, OrderStatus.DELIVERED));

		MvcTestResult result = changeStatus(ORDER_ID, "{\"status\": \"delivered\"}");

		assertProblem(result, HttpStatus.CONFLICT, "illegal-status-transition");
		assertThat(result).bodyJson().extractingPath("$.currentStatus").isEqualTo("approved");
		assertThat(result).bodyJson().extractingPath("$.requestedStatus").isEqualTo("delivered");
		assertThat(result).bodyJson()
			.extractingPath("$.allowedStatuses")
			.isEqualTo(List.of("invoiced", "canceled", "unavailable"));
	}

	@Test
	void concurrentModificationReturns409() {
		given(orderService.changeStatus(any(), any(), any()))
			.willThrow(new ObjectOptimisticLockingFailureException("Order", ORDER_ID));

		assertProblem(changeStatus(ORDER_ID, "{\"status\": \"shipped\"}"), HttpStatus.CONFLICT,
				"concurrent-modification");
	}

	@Test
	void changeStatusReportsInvalidIdAndMissingStatusTogether() {
		assertValidationFailed(changeStatus("123", "{}"), "id", "status");
	}

	@ParameterizedTest
	@ValueSource(strings = { "\"lost\"", "\"SHIPPED\"", "4" })
	void changeStatusRejectsUnknownStatuses(String status) {
		assertProblem(changeStatus(ORDER_ID, "{\"status\": " + status + "}"), HttpStatus.BAD_REQUEST,
				"malformed-request");
	}

	@Test
	void errorsRaisedBySpringAlsoHaveAnAbsoluteType() {
		assertProblem(mvc.delete().uri("/api/orders").with(customer()).exchange(), HttpStatus.METHOD_NOT_ALLOWED, "method-not-allowed");
		assertProblem(mvc.post()
			.uri("/api/orders")
			.with(customer())
			.contentType(MediaType.TEXT_PLAIN)
			.content("x")
			.exchange(), HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	@Test
	void unexpectedErrorsReturn500WithoutDetails() {
		given(orderService.get(CUSTOMER, ORDER_ID)).willThrow(new IllegalStateException("secret internals"));

		MvcTestResult result = mvc.get().uri("/api/orders/{id}", ORDER_ID).with(customer()).exchange();

		assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, "internal-error");
		assertThat(result).bodyText().doesNotContain("secret");
	}

	@Test
	void aRequestWithoutATokenReturns401() {
		MvcTestResult result = mvc.get().uri("/api/orders/{id}", ORDER_ID).exchange();

		assertProblem(result, HttpStatus.UNAUTHORIZED, "unauthorized");
		assertThat(result).headers().hasHeaderSatisfying("WWW-Authenticate",
				values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		then(orderService).shouldHaveNoInteractions();
	}

	/** The body is invalid in each case: a caller without the role does not get as far as a 400. */
	@Test
	void aTokenWithoutASuitableRoleReturns403() {
		assertForbidden(create("{}", jwt()));
		assertForbidden(create("{}", seller()));
		assertForbidden(changeStatus("123", "{}", jwt()));
		assertForbidden(mvc.get().uri("/api/orders/123").with(jwt()).exchange());
		assertForbidden(mvc.get().uri("/api/orders").with(jwt()).exchange());
	}

	@Test
	void aCustomerOrSellerTokenWithoutItsIdReturns403() {
		assertForbidden(create(VALID_ORDER, token("CUSTOMER", Map.of("seller_id", SELLER_ID))));
		assertForbidden(mvc.get().uri("/api/orders").with(token("CUSTOMER", Map.of("customer_id", ""))).exchange());
		assertForbidden(
				mvc.get().uri("/api/orders").with(token("SELLER", Map.of("customer_id", CUSTOMER_ID))).exchange());
	}

	@Test
	void pathsOutsideTheApiAreDeniedEvenToAdmins() {
		assertForbidden(mvc.get().uri("/other").with(admin()).exchange());
	}

	@Test
	void theActorOfASellerCarriesTheSellerId() {
		Actor actor = new Actor("user", Set.of(Role.SELLER), null, SELLER_ID);
		given(orderService.get(actor, ORDER_ID)).willReturn(detail(OrderStatus.SHIPPED));

		assertThat(mvc.get().uri("/api/orders/{id}", ORDER_ID).with(seller())).hasStatusOk();
	}

	@Test
	void createForAnotherCustomerReturns403() {
		given(orderService.create(any(), any())).willThrow(new OrderCreationNotPermittedException(CUSTOMER_ID));

		assertProblem(create(VALID_ORDER), HttpStatus.FORBIDDEN, "forbidden");
	}

	@Test
	void aStatusChangeThatIsNotPermittedReturns403WithTheStatuses() {
		given(orderService.changeStatus(any(), any(), any()))
			.willThrow(new StatusChangeNotPermittedException(OrderStatus.SHIPPED, OrderStatus.CANCELED));

		MvcTestResult result = changeStatus(ORDER_ID, "{\"status\": \"canceled\"}", customer());

		assertProblem(result, HttpStatus.FORBIDDEN, "status-change-not-permitted");
		assertThat(result).bodyJson().extractingPath("$.currentStatus").isEqualTo("shipped");
		assertThat(result).bodyJson().extractingPath("$.requestedStatus").isEqualTo("canceled");
	}

	/** Security exceptions from inside a controller call must not end in the handler for unexpected errors. */
	@Test
	void securityExceptionsFromTheControllerCallAreNotInternalErrors() {
		given(orderService.get(CUSTOMER, ORDER_ID)).willThrow(new AccessDeniedException("secret internals"));
		assertForbidden(mvc.get().uri("/api/orders/{id}", ORDER_ID).with(customer()).exchange());

		given(orderService.list(any(), any(), any())).willThrow(new BadCredentialsException("secret internals"));
		assertProblem(list(""), HttpStatus.UNAUTHORIZED, "unauthorized");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void deniedRequestsAreNotLogged(CapturedOutput output) {
		given(orderService.get(CUSTOMER, ORDER_ID)).willThrow(new AccessDeniedException("denied"));
		given(orderService.create(any(), any())).willThrow(new OrderCreationNotPermittedException(CUSTOMER_ID));
		given(orderService.changeStatus(any(), any(), any()))
			.willThrow(new StatusChangeNotPermittedException(OrderStatus.SHIPPED, OrderStatus.CANCELED));

		assertThat(mvc.get().uri("/api/orders/{id}", ORDER_ID)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertForbidden(create(VALID_ORDER, seller()));
		assertForbidden(mvc.get().uri("/api/orders/{id}", ORDER_ID).with(customer()).exchange());
		assertThat(create(VALID_ORDER)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(changeStatus(ORDER_ID, "{\"status\": \"canceled\"}")).hasStatus(HttpStatus.FORBIDDEN);

		assertThat(output).doesNotContain("WARN", "ERROR", "Exception");
	}

	private MvcTestResult create(String body) {
		return create(body, customer());
	}

	private MvcTestResult create(String body, RequestPostProcessor token) {
		return mvc.post()
			.uri("/api/orders")
			.with(token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private MvcTestResult changeStatus(String id, String body) {
		return changeStatus(id, body, admin());
	}

	private MvcTestResult changeStatus(String id, String body, RequestPostProcessor token) {
		return mvc.post()
			.uri("/api/orders/{id}/status-changes", id)
			.with(token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private MvcTestResult list(String query) {
		return mvc.get().uri(URI.create("/api/orders?" + query)).with(customer()).exchange();
	}

	private void assertListCalledWith(String query, OrderFilter filter, Pageable pageable) {
		given(orderService.list(any(), any(), any())).willReturn(new PageImpl<>(List.of(), pageable, 0));

		assertThat(list(query)).hasStatusOk();

		then(orderService).should().list(eq(CUSTOMER), eq(filter), eq(pageable));
	}

	private MvcTestResult createWithKey(String key) {
		return mvc.post()
			.uri("/api/orders")
			.with(customer())
			.header("Idempotency-Key", key)
			.contentType(MediaType.APPLICATION_JSON)
			.content(VALID_ORDER)
			.exchange();
	}

	private static RequestPostProcessor customer() {
		return token("CUSTOMER", Map.of("customer_id", CUSTOMER_ID));
	}

	private static RequestPostProcessor seller() {
		return token("SELLER", Map.of("seller_id", SELLER_ID));
	}

	private static RequestPostProcessor admin() {
		return token("ADMIN", Map.of());
	}

	private static RequestPostProcessor token(String role, Map<String, Object> claims) {
		return jwt().jwt(jwt -> jwt.subject("user").claims(all -> all.putAll(claims)))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

	private static void assertForbidden(MvcTestResult result) {
		assertProblem(result, HttpStatus.FORBIDDEN, "forbidden");
		assertThat(result).bodyText().doesNotContain("secret");
	}

	private static void assertProblem(MvcTestResult result, HttpStatus status, String name) {
		assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("urn:olist-order-service:problem:" + name);
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
		assertThat(result).bodyJson().extractingPath("$.title").asString().isNotBlank();
		assertThat(result).bodyJson().extractingPath("$.detail").asString().isNotBlank();
	}

	private static void assertValidationFailed(MvcTestResult result, String... fields) {
		assertProblem(result, HttpStatus.BAD_REQUEST, "validation-failed");
		assertThat(result).bodyJson()
			.extractingPath("$.errors[*].field")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactly((Object[]) fields);
	}

	private static String orderWith(String lines, String payments) {
		return "{\"customerId\": \"%s\", \"lines\": [%s], \"payments\": [%s]}".formatted(CUSTOMER_ID, lines, payments);
	}

	private static String repeat(String json, int times) {
		return String.join(",", Collections.nCopies(times, json));
	}

	private static OrderDetail detail(OrderStatus status) {
		return new OrderDetail(ORDER_ID, CUSTOMER_ID, status, PURCHASED_AT, null, null, null, null,
				new OrderDetail.DeliveryAddress("01310", "sao paulo", "SP"),
				List.of(new OrderDetail.Line(1, PRODUCT_ID, "health_beauty", SELLER_ID, new BigDecimal("10.50"),
						new BigDecimal("2.00"), null)),
				List.of(new OrderDetail.OrderPayment(1, PaymentType.CREDIT_CARD, 3, new BigDecimal("12.50"))),
				new BigDecimal("10.50"), new BigDecimal("2.00"), new BigDecimal("12.50"));
	}

}
