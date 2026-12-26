package io.github.rcanbinici.orders.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import io.github.rcanbinici.orders.EventReader;
import io.github.rcanbinici.orders.EventSchemas;
import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.CategoryRepository;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole application over HTTP. Requests commit, so the test deletes its own data. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class OrderApiIT {

	private static final String NOW = "2026-01-15T12:00:00Z";

	private static final String PROBLEM = "urn:olist-order-service:problem:";

	private static final KeyPair KEYS = rsaKeys();

	private static final JwtEncoder TOKENS = NimbusJwtEncoder
		.withKeyPair((RSAPublicKey) KEYS.getPublic(), (RSAPrivateKey) KEYS.getPrivate())
		.build();

	@TestBean
	private Clock clock;

	/** Trusts the key of this test instead of the keys of a Keycloak realm. */
	@TestBean
	private JwtDecoder jwtDecoder;

	@LocalServerPort
	private int port;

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
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transaction;

	@Autowired
	private KafkaConnectionDetails kafka;

	private RestTestClient client;

	private Customer customer;

	private List<Product> twoProducts;

	private List<Seller> twoSellers;

	static Clock clock() {
		return Clock.fixed(Instant.parse(NOW), ZoneOffset.UTC);
	}

	static JwtDecoder jwtDecoder() {
		return NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
	}

	@BeforeEach
	void seed() {
		client = clientOf("ADMIN", Map.of());
		customer = customers.save(TestData.customer());
		Category translated = categories.save(TestData.category());
		Category untranslated = categories.save(new Category("pc_gamer", null));
		twoProducts = products.saveAll(List.of(TestData.product(translated), TestData.product(untranslated)));
		twoSellers = sellers.saveAll(List.of(TestData.seller(), TestData.seller()));
	}

	@AfterEach
	void deleteData() {
		orders.deleteAll();
		products.deleteAll();
		categories.deleteAll();
		sellers.deleteAll();
		customers.deleteAll();
		jdbc.update("DELETE FROM outbox_event");
	}

	@Test
	void anOrderGoesThroughItsWholeLifecycle() {
		URI location = createOrder();

		get(location).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.customerId").isEqualTo(customer.getId())
			.jsonPath("$.status").isEqualTo("created")
			.jsonPath("$.purchasedAt").isEqualTo(NOW)
			.jsonPath("$.approvedAt").isEmpty()
			.jsonPath("$.estimatedDeliveryAt").isEmpty()
			.jsonPath("$.deliveryAddress.zipCodePrefix").isEqualTo("01310")
			.jsonPath("$.lines.length()").isEqualTo(2)
			.jsonPath("$.lines[0].lineNumber").isEqualTo(1)
			.jsonPath("$.lines[0].productId").isEqualTo(twoProducts.get(0).getId())
			.jsonPath("$.lines[0].productCategory").isEqualTo("health_beauty")
			.jsonPath("$.lines[0].shippingLimitAt").isEqualTo("2026-01-20T00:00:00.123456Z")
			.jsonPath("$.lines[1].sellerId").isEqualTo(twoSellers.get(1).getId())
			.jsonPath("$.lines[1].productCategory").isEqualTo("pc_gamer")
			.jsonPath("$.payments[0].type").isEqualTo("credit_card")
			.jsonPath("$.payments[1].sequence").isEqualTo(2)
			.jsonPath("$.itemsTotal").isEqualTo(30.0)
			.jsonPath("$.freightTotal").isEqualTo(5.5)
			.jsonPath("$.paymentsTotal").isEqualTo(35.5);

		assertChange(location, "approved", NOW, null, null);
		assertChange(location, "invoiced", NOW, null, null);
		assertChange(location, "processing", NOW, null, null);
		assertChange(location, "shipped", NOW, NOW, null);
		assertChange(location, "delivered", NOW, NOW, NOW);

		changeStatus(location, "canceled").expectStatus()
			.isEqualTo(409)
			.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "illegal-status-transition")
			.jsonPath("$.currentStatus").isEqualTo("delivered")
			.jsonPath("$.requestedStatus").isEqualTo("canceled")
			.jsonPath("$.allowedStatuses").isArray()
			.jsonPath("$.allowedStatuses.length()").isEqualTo(0);

		get("/api/orders?status=delivered&customerId=" + customer.getId()).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.page.totalElements").isEqualTo(1)
			.jsonPath("$.content[0].id").isEqualTo(idOf(location))
			.jsonPath("$.content[0].lineCount").isEqualTo(2)
			.jsonPath("$.content[0].total").isEqualTo(35.5);
		assertTotal("status=created&customerId=" + customer.getId(), 0);
		assertTotal("status=delivered&customerId=" + OrderIds.newId(), 0);
	}

	/** Nothing is called directly here: the scheduled relay publishes what the requests wrote. */
	@Test
	void consumersGetTheEventsOfAnOrderInOrder() {
		URI location = createOrder();
		changeStatus(location, "approved").expectStatus().isOk();
		String orderId = idOf(location);

		try (EventReader reader = new EventReader(kafka)) {
			List<ConsumerRecord<String, String>> records = reader.awaitOrder(orderId, Duration.ofSeconds(20),
					found -> found.size() >= 2);

			assertThat(records).hasSize(2);
			JsonNode created = assertEvent(records.get(0), orderId, "OrderCreated", 0);
			assertThat(created.path("customerId").asString()).isEqualTo(customer.getId());
			assertThat(created.path("status").asString()).isEqualTo("created");
			assertThat(created.path("lines")).hasSize(2);
			assertThat(created.path("lines").path(1).path("productId").asString())
				.isEqualTo(twoProducts.get(1).getId());
			assertThat(created.path("lines").path(1).path("price").asString()).isEqualTo("20.00");
			assertThat(created.path("payments")).hasSize(2);
			assertThat(created.path("paymentsTotal").asString()).isEqualTo("35.50");
			JsonNode changed = assertEvent(records.get(1), orderId, "OrderStatusChanged", 1);
			assertThat(changed.path("previousStatus").asString()).isEqualTo("created");
			assertThat(changed.path("newStatus").asString()).isEqualTo("approved");
			assertThat(changed.path("changedAt").asString()).isEqualTo(NOW);
		}
	}

	@Test
	void aCreateResponseEqualsALaterRead() {
		String created = post("/api/orders", orderJson(twoProducts.get(1).getId(), "35.5")).expectStatus()
			.isCreated()
			.expectBody(String.class)
			.returnResult()
			.getResponseBody();

		String read = get("/api/orders/" + orders.findAll().getFirst().getId()).expectBody(String.class)
			.returnResult()
			.getResponseBody();

		assertThat(read).isEqualTo(created);
	}

	@Test
	void purchasedFromIsInclusiveAndPurchasedToExclusive() {
		createOrder();

		assertTotal("purchasedFrom=" + NOW, 1);
		assertTotal("purchasedTo=" + NOW, 0);
		assertTotal("purchasedFrom=2026-01-15T12:00:00.000001Z", 0);
		assertTotal("purchasedTo=2026-01-15T12:00:00.000001Z", 1);
	}

	@Test
	void ordersWithTheSamePurchaseTimeAppearOnExactlyOnePage() {
		Set<String> expected = new HashSet<>();
		for (int i = 0; i < 5; i++) {
			expected.add(idOf(createOrder()));
		}

		Set<String> seen = new HashSet<>();
		for (int page = 0; page < 5; page++) {
			get("/api/orders?size=1&page=" + page).expectBody()
				.jsonPath("$.content[0].id").value(id -> seen.add((String) id));
		}

		assertThat(seen).isEqualTo(expected);
	}

	@Test
	void pageSizeIsCappedAndOtherSortPropertiesAreRejected() {
		get("/api/orders?size=500").expectStatus().isOk().expectBody().jsonPath("$.page.size").isEqualTo(100);
		get("/api/orders").expectStatus().isOk().expectBody().jsonPath("$.page.size").isEqualTo(20);
		get("/api/orders?sort=price").expectStatus().isBadRequest();
	}

	@Test
	void anUnknownProductIsRejectedAndNothingIsStored() {
		String unknownId = OrderIds.newId();

		post("/api/orders", orderJson(unknownId, "35.50")).expectStatus()
			.isEqualTo(422)
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "unknown-reference")
			.jsonPath("$.unknownReferences.length()").isEqualTo(1)
			.jsonPath("$.unknownReferences[0].type").isEqualTo("product")
			.jsonPath("$.unknownReferences[0].id").isEqualTo(unknownId);

		assertThat(orders.count()).isZero();
	}

	@Test
	void paymentsThatDoNotMatchTheLinesAreRejected() {
		post("/api/orders", orderJson(twoProducts.get(1).getId(), "35.49")).expectStatus()
			.isEqualTo(422)
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "payment-total-mismatch")
			.jsonPath("$.orderTotal").isEqualTo(35.5)
			.jsonPath("$.paymentsTotal").isEqualTo(35.49);

		assertThat(orders.count()).isZero();
	}

	@Test
	void aCustomerWithoutAnAddressNeedsADeliveryAddress() {
		customer = customers.save(new Customer(OrderIds.newId(), null));

		post("/api/orders", orderJson(twoProducts.get(1).getId(), "35.50")).expectStatus()
			.isEqualTo(422)
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "delivery-address-required");
	}

	/** Another transaction holds the order row while the request has already read the old version. */
	@Test
	void aConcurrentChangeIsReportedAsAConflict() {
		URI location = createOrder();

		CompletableFuture<RestTestClient.ResponseSpec> response = transaction.execute(status -> {
			jdbc.update("UPDATE orders SET version = version + 1 WHERE id = ?", idOf(location));
			CompletableFuture<RestTestClient.ResponseSpec> pending = CompletableFuture
				.supplyAsync(() -> changeStatus(location, "approved"));
			await().until(() -> jdbc.queryForObject(
					"SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class) == 1);
			return pending;
		});

		response.join()
			.expectStatus()
			.isEqualTo(409)
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "concurrent-modification");
		get(location).expectBody().jsonPath("$.status").isEqualTo("created");
	}

	@Test
	void theListContainsOnlyVisibleOrders() {
		Customer other = customers.save(TestData.customer());
		Seller first = twoSellers.get(0);
		Seller second = twoSellers.get(1);
		// The first seller has two lines in one order, which a join would count twice.
		Order mixed = saveOrder(customer, first, first, second);
		Order ofFirst = saveOrder(other, first);
		Order ofSecond = saveOrder(other, second);

		RestTestClient admin = client;
		assertListed(admin, "", mixed, ofFirst, ofSecond);
		assertListed(admin, "customerId=" + other.getId(), ofFirst, ofSecond);

		client = clientOf("CUSTOMER", Map.of("customer_id", customer.getId()));
		assertListed(client, "", mixed);
		assertListed(client, "customerId=" + customer.getId(), mixed);
		assertListed(client, "customerId=" + other.getId());

		client = clientOf("SELLER", Map.of("seller_id", first.getId()));
		assertListed(client, "", mixed, ofFirst);
		assertListed(client, "customerId=" + other.getId(), ofFirst);
		get("/api/orders?size=1&page=1").expectBody()
			.jsonPath("$.content.length()").isEqualTo(1)
			.jsonPath("$.page.totalElements").isEqualTo(2)
			.jsonPath("$.page.totalPages").isEqualTo(2);
	}

	/** The Olist data has orders without lines. */
	@Test
	void theListShowsTheLineTotalsOfEachOrder() {
		Order twoLines = saveOrder(customer, twoSellers.get(0), twoSellers.get(1));
		Order noLines = saveOrder(customer);

		String list = get("/api/orders").expectStatus()
			.isOk()
			.expectBody(String.class)
			.returnResult()
			.getResponseBody();

		// Compared as text, because the amounts must keep two decimals.
		String common = "\",\"customerId\":\"%s\",\"status\":\"created\",\"purchasedAt\":\"%s\","
			.formatted(customer.getId(), TestData.PURCHASED_AT);
		assertThat(list).contains(twoLines.getId() + common + "\"lineCount\":2,\"total\":25.00}")
			.contains(noLines.getId() + common + "\"lineCount\":0,\"total\":0.00}");
	}

	@Test
	void aCustomerOrdersOnlyForThemselves() {
		client = clientOf("CUSTOMER", Map.of("customer_id", customer.getId()));
		URI location = createOrder();
		get(location).expectStatus().isOk();

		customer = customers.save(TestData.customer());
		post("/api/orders", orderJson(twoProducts.get(1).getId(), "35.50")).expectStatus()
			.isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo(PROBLEM + "forbidden");
		assertThat(orders.count()).isEqualTo(1);
	}

	@Test
	void anExpiredTokenOrOneSignedWithAnotherKeyIsUnauthorized() {
		Instant now = Instant.now();
		String expired = token(TOKENS, "ADMIN", Map.of(), now.minusSeconds(600));
		KeyPair otherKeys = rsaKeys();
		String foreign = token(NimbusJwtEncoder
			.withKeyPair((RSAPublicKey) otherKeys.getPublic(), (RSAPrivateKey) otherKeys.getPrivate())
			.build(), "ADMIN", Map.of(), now.plusSeconds(600));

		for (String token : List.of(expired, foreign)) {
			client = clientWith(token);
			get("/api/orders").expectStatus()
				.isUnauthorized()
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody()
				.jsonPath("$.type").isEqualTo(PROBLEM + "unauthorized");
		}
	}

	/** Checks key, headers, schema and envelope, and returns the data. */
	private static JsonNode assertEvent(ConsumerRecord<String, String> record, String orderId, String eventType,
			long orderVersion) {
		EventSchemas.assertValid(record.value());
		JsonNode event = JsonMapper.shared().readTree(record.value());
		assertThat(record.key()).isEqualTo(orderId);
		assertThat(header(record, "eventId")).isEqualTo(event.path("eventId").asString());
		assertThat(header(record, "eventType")).isEqualTo(eventType);
		assertThat(event.path("eventType").asString()).isEqualTo(eventType);
		assertThat(event.path("occurredAt").asString()).isEqualTo(NOW);
		assertThat(event.path("orderId").asString()).isEqualTo(orderId);
		assertThat(event.path("orderVersion").asLong()).isEqualTo(orderVersion);
		return event.path("data");
	}

	private static String header(ConsumerRecord<String, String> record, String name) {
		return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
	}

	private void assertListed(RestTestClient caller, String query, Order... expected) {
		List<String> ids = new ArrayList<>();
		caller.get()
			.uri("/api/orders?" + query)
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.page.totalElements").isEqualTo(expected.length)
			.jsonPath("$.content[*].id").value(listed -> ((List<?>) listed).forEach(id -> ids.add((String) id)));
		assertThat(ids).containsExactlyInAnyOrderElementsOf(Stream.of(expected).map(Order::getId).toList());
	}

	private Order saveOrder(Customer orderCustomer, Seller... lineSellers) {
		Order order = TestData.order(orderCustomer);
		for (Seller seller : lineSellers) {
			order.addLine(twoProducts.get(0), seller, null, TestData.money("10.00"), TestData.money("2.50"));
		}
		return orders.save(order);
	}

	private RestTestClient clientOf(String role, Map<String, String> ids) {
		return clientWith(token(TOKENS, role, ids, Instant.now().plusSeconds(600)));
	}

	private RestTestClient clientWith(String token) {
		return RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + port)
			.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.build();
	}

	/** The same claims as in a token from Keycloak. */
	private static String token(JwtEncoder encoder, String role, Map<String, String> ids, Instant expiresAt) {
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject("user")
			.issuedAt(expiresAt.minusSeconds(900))
			.expiresAt(expiresAt)
			.claim("realm_access", Map.of("roles", List.of(role)))
			.claims(all -> all.putAll(ids))
			.build();
		return encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
	}

	private static KeyPair rsaKeys() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private URI createOrder() {
		URI location = post("/api/orders", orderJson(twoProducts.get(1).getId(), "35.50")).expectStatus()
			.isCreated()
			.returnResult(String.class)
			.getResponseHeaders()
			.getLocation();
		assertThat(location.toString()).matches("/api/orders/[0-9a-f]{32}");
		return location;
	}

	/** Two lines that cost 35.50 with freight, with unusual but valid number formats. */
	private String orderJson(String secondProductId, String paymentsTotal) {
		return """
				{
				  "customerId": "%s",
				  "lines": [
				    {"productId": "%s", "sellerId": "%s", "price": 10, "freightValue": 2.5,
				     "shippingLimitAt": "2026-01-20T00:00:00.123456789Z"},
				    {"productId": "%s", "sellerId": "%s", "price": 20.00, "freightValue": 3}
				  ],
				  "payments": [
				    {"type": "credit_card", "installments": 3, "amount": %s},
				    {"type": "voucher", "installments": 1, "amount": 0}
				  ]
				}
				""".formatted(customer.getId(), twoProducts.get(0).getId(), twoSellers.get(0).getId(), secondProductId,
				twoSellers.get(1).getId(), paymentsTotal);
	}

	private void assertChange(URI order, String status, String approvedAt, String deliveredToCarrierAt,
			String deliveredToCustomerAt) {
		changeStatus(order, status).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo(status)
			.jsonPath("$.approvedAt").value(value -> assertThat(value).isEqualTo(approvedAt))
			.jsonPath("$.deliveredToCarrierAt").value(value -> assertThat(value).isEqualTo(deliveredToCarrierAt))
			.jsonPath("$.deliveredToCustomerAt").value(value -> assertThat(value).isEqualTo(deliveredToCustomerAt));
	}

	private void assertTotal(String query, int total) {
		get("/api/orders?" + query).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.page.totalElements").isEqualTo(total);
	}

	private RestTestClient.ResponseSpec changeStatus(URI order, String status) {
		return post(order + "/status-changes", "{\"status\": \"%s\"}".formatted(status));
	}

	private RestTestClient.ResponseSpec get(URI uri) {
		return get(uri.toString());
	}

	private RestTestClient.ResponseSpec get(String uri) {
		return client.get().uri(uri).exchange();
	}

	private RestTestClient.ResponseSpec post(String uri, String json) {
		return client.post().uri(uri).contentType(MediaType.APPLICATION_JSON).body(json).exchange();
	}

	private static String idOf(URI location) {
		return location.toString().substring("/api/orders/".length());
	}

}
