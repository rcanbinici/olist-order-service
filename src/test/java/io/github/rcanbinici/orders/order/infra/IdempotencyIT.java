package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Create requests with an Idempotency-Key over HTTP. The schedules are off: the test runs the cleanup itself, and no
 * relay touches the outbox rows it counts. Requests commit, so the test deletes its own data.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "orders.outbox.relay.enabled=false", "orders.idempotency.cleanup.enabled=false" })
@Import(TestcontainersConfiguration.class)
class IdempotencyIT {

	private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

	private static final Duration RETENTION = Duration.ofHours(24);

	private static final String KEY = "8e03978e-40d5-43e8-bc93-6894a57f9324";

	private static final String REPLAYED = "Idempotent-Replayed";

	private static final String PROBLEM = "urn:olist-order-service:problem:";

	private static final MovableClock TIME = new MovableClock();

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
	private IdempotencyKeyCleanup cleanup;

	@Autowired
	private OrderRepository orders;

	@Autowired
	private CustomerRepository customers;

	@Autowired
	private ProductRepository products;

	@Autowired
	private SellerRepository sellers;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transaction;

	private RestTestClient client;

	private Customer customer;

	private Product product;

	private Seller seller;

	static Clock clock() {
		return TIME;
	}

	static JwtDecoder jwtDecoder() {
		return NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
	}

	@BeforeEach
	void seed() {
		TIME.now = NOW;
		client = clientOf("user");
		customer = customers.save(TestData.customer());
		product = products.save(TestData.product(null));
		seller = sellers.save(TestData.seller());
	}

	@AfterEach
	void deleteData() {
		jdbc.update("DELETE FROM idempotency_key");
		orders.deleteAll();
		products.deleteAll();
		sellers.deleteAll();
		customers.deleteAll();
		jdbc.update("DELETE FROM outbox_event");
	}

	@Test
	void aRepeatedRequestGetsTheSameOrder() {
		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));
		EntityExchangeResult<String> second = create(KEY, orderJson("12.50"));

		assertCreated(first);
		assertReplayOf(first, second);
		assertThat(second.getResponseBody()).isEqualTo(first.getResponseBody());
		assertRows(1, 1, 1);
	}

	/** Other white space, another order of the JSON keys and other notations of the same numbers. */
	@Test
	void theFormattingOfTheRequestDoesNotMatter() {
		String reformatted = """
				{"payments":[{"amount":12.5,"installments":1,"type":"credit_card"}],"lines":[{"freightValue":2.50,\
				"price":1e1,"sellerId":"%s","productId":"%s"}],"deliveryAddress":null,"customerId":"%s"}"""
			.formatted(seller.getId(), product.getId(), customer.getId());

		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));

		assertReplayOf(first, create(KEY, reformatted));
		assertRows(1, 1, 1);
	}

	@Test
	void aReplayShowsTheOrderAsItIsNow() {
		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));
		client.post()
			.uri(first.getResponseHeaders().getLocation() + "/status-changes")
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"status\": \"approved\"}")
			.exchange()
			.expectStatus()
			.isOk();

		EntityExchangeResult<String> second = create(KEY, orderJson("12.50"));

		assertReplayOf(first, second);
		assertThat(json(second).path("status").asString()).isEqualTo("approved");
	}

	/** The payments of the second request do not match its lines either, but the used key is the actual mistake. */
	@Test
	void aDifferentRequestWithTheSameKeyIsRejected() {
		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));

		assertProblem(create(KEY, orderJson("99.99")), "idempotency-key-reused");

		assertRows(1, 1, 1);
		assertReplayOf(first, create(KEY, orderJson("12.50")));
	}

	@Test
	void withoutAKeyEveryRequestCreatesAnOrder() {
		assertCreated(create(null, orderJson("12.50")));
		assertCreated(create(null, orderJson("12.50")));

		assertRows(2, 2, 0);
	}

	@Test
	void theSameKeyOfTwoCallersIsTwoKeys() {
		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));
		client = clientOf("another user");
		EntityExchangeResult<String> second = create(KEY, orderJson("12.50"));

		assertCreated(second);
		assertThat(second.getResponseHeaders().getLocation()).isNotEqualTo(first.getResponseHeaders().getLocation());
		assertRows(2, 2, 2);
	}

	@Test
	void aFailedRequestDoesNotUseUpTheKey() {
		String unknownProduct = orderJson("12.50").replace(product.getId(), OrderIds.newId());

		assertProblem(create(KEY, unknownProduct), "unknown-reference");
		assertRows(0, 0, 0);

		assertCreated(create(KEY, orderJson("12.50")));
		assertRows(1, 1, 1);
	}

	/**
	 * The lock on the customer row makes sure that the requests overlap. The first request stores the key and then
	 * inserts its order. That insert checks the foreign key to the customer with SELECT ... FOR KEY SHARE, which has to
	 * wait for the FOR UPDATE of this test; the plain SELECT that loads the customer earlier would not wait. The second
	 * request does not get that far: it waits at the insert of the key, which the first one has not committed yet. So
	 * both are waiting before this test releases the row.
	 */
	@Test
	void twoSimultaneousRequestsCreateOneOrder() {
		List<CompletableFuture<EntityExchangeResult<String>>> requests = transaction.execute(status -> {
			jdbc.queryForObject("SELECT id FROM customer WHERE id = ? FOR UPDATE", String.class, customer.getId());
			List<CompletableFuture<EntityExchangeResult<String>>> pending = Stream.of(1, 2)
				.map(request -> CompletableFuture.supplyAsync(() -> create(KEY, orderJson("12.50"))))
				.toList();
			await().until(() -> jdbc.queryForObject(
					"SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class) == 2);
			return pending;
		});

		List<EntityExchangeResult<String>> responses = requests.stream().map(CompletableFuture::join).toList();

		assertThat(responses).extracting(response -> response.getStatus().value()).containsExactly(201, 201);
		assertThat(responses).extracting(response -> response.getResponseHeaders().getLocation())
			.doesNotContainNull()
			.containsOnly(responses.getFirst().getResponseHeaders().getLocation());
		assertThat(responses).extracting(response -> response.getResponseHeaders().getFirst(REPLAYED))
			.containsExactlyInAnyOrder(null, "true");
		assertRows(1, 1, 1);
	}

	/** The cleanup does not run here, so the expired key is still in the table. */
	@Test
	void anExpiredKeyCreatesANewOrder() {
		EntityExchangeResult<String> first = create(KEY, orderJson("12.50"));

		TIME.now = NOW.plus(RETENTION);
		assertReplayOf(first, create(KEY, orderJson("12.50")));

		TIME.now = NOW.plus(RETENTION).plusMillis(1);
		EntityExchangeResult<String> afterwards = create(KEY, orderJson("12.50"));
		assertCreated(afterwards);
		assertThat(afterwards.getResponseHeaders().getLocation())
			.isNotEqualTo(first.getResponseHeaders().getLocation());
		assertReplayOf(afterwards, create(KEY, orderJson("12.50")));
		assertRows(2, 2, 1);
	}

	/** One more than a batch is expired, so the cleanup needs a second one. */
	@Test
	void theCleanupDeletesOnlyExpiredKeys() {
		assertCreated(create("new", orderJson("12.50")));
		String orderId = orders.findAll().getFirst().getId();
		insertKeys(IdempotencyKeyCleanup.BATCH_SIZE + 1, "expired", orderId, NOW.minus(RETENTION).minusMillis(1));
		insertKeys(1, "last moment", orderId, NOW.minus(RETENTION));

		cleanup.deleteExpiredKeys();

		assertThat(jdbc.queryForList("SELECT idempotency_key FROM idempotency_key", String.class))
			.containsExactlyInAnyOrder("new", "last moment 1");
		assertThat(orders.count()).isEqualTo(1);
	}

	private void insertKeys(int count, String name, String orderId, Instant createdAt) {
		jdbc.update("""
				INSERT INTO idempotency_key (caller, idempotency_key, request_fingerprint, order_id, created_at)
				SELECT 'user', ? || ' ' || n, repeat('0', 64), ?, CAST(? AS timestamptz)
				FROM generate_series(1, ?) AS n
				""", name, orderId, createdAt.toString(), count);
	}

	private static void assertCreated(EntityExchangeResult<String> response) {
		assertThat(response.getStatus().value()).isEqualTo(201);
		assertThat(response.getResponseHeaders().getLocation())
			.hasPath("/api/orders/" + json(response).path("id").asString());
		assertThat(response.getResponseHeaders().getFirst(REPLAYED)).isNull();
	}

	private static void assertReplayOf(EntityExchangeResult<String> first, EntityExchangeResult<String> second) {
		assertThat(second.getStatus().value()).isEqualTo(201);
		assertThat(second.getResponseHeaders().getLocation()).isNotNull()
			.isEqualTo(first.getResponseHeaders().getLocation());
		assertThat(second.getResponseHeaders().getFirst(REPLAYED)).isEqualTo("true");
		assertThat(json(second).path("id")).isEqualTo(json(first).path("id"));
	}

	private static void assertProblem(EntityExchangeResult<String> response, String name) {
		assertThat(response.getStatus().value()).isEqualTo(422);
		assertThat(response.getResponseHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(json(response).path("type").asString()).isEqualTo(PROBLEM + name);
	}

	private void assertRows(int expectedOrders, int expectedEvents, int expectedKeys) {
		assertThat(count("orders")).as("orders").isEqualTo(expectedOrders);
		assertThat(count("outbox_event")).as("events").isEqualTo(expectedEvents);
		assertThat(count("idempotency_key")).as("keys").isEqualTo(expectedKeys);
	}

	private int count(String table) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
	}

	private EntityExchangeResult<String> create(String key, String json) {
		RestTestClient.RequestBodySpec request = client.post()
			.uri("/api/orders")
			.contentType(MediaType.APPLICATION_JSON);
		if (key != null) {
			request.header("Idempotency-Key", key);
		}
		return request.body(json).exchange().returnResult(String.class);
	}

	/** One line that costs 12.50 with freight. */
	private String orderJson(String paymentAmount) {
		return """
				{
				  "customerId": "%s",
				  "lines": [{"productId": "%s", "sellerId": "%s", "price": 10, "freightValue": 2.5}],
				  "payments": [{"type": "credit_card", "installments": 1, "amount": %s}]
				}
				""".formatted(customer.getId(), product.getId(), seller.getId(), paymentAmount);
	}

	private static JsonNode json(EntityExchangeResult<String> response) {
		return JsonMapper.shared().readTree(response.getResponseBody());
	}

	private RestTestClient clientOf(String subject) {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(subject)
			.issuedAt(now)
			.expiresAt(now.plusSeconds(600))
			.claim("realm_access", Map.of("roles", List.of("ADMIN")))
			.build();
		return RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + port)
			.defaultHeader(HttpHeaders.AUTHORIZATION,
					"Bearer " + TOKENS.encode(JwtEncoderParameters.from(claims)).getTokenValue())
			.build();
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

	private static final class MovableClock extends Clock {

		private volatile Instant now = NOW;

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return Clock.fixed(now, zone);
		}

	}

}
