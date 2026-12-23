package io.github.rcanbinici.orders.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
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
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The whole application over HTTP. Requests commit, so the test deletes its own data. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class OrderApiIT {

	private static final String NOW = "2026-01-15T12:00:00Z";

	private static final String PROBLEM = "urn:olist-order-service:problem:";

	@TestBean
	private Clock clock;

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

	private RestTestClient client;

	private Customer customer;

	private List<Product> twoProducts;

	private List<Seller> twoSellers;

	static Clock clock() {
		return Clock.fixed(Instant.parse(NOW), ZoneOffset.UTC);
	}

	@BeforeEach
	void seed() {
		client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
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
