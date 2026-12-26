package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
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
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/** Real tokens from a real Keycloak with the committed realm file. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@Testcontainers
class KeycloakSecurityIT {

	// The ids of the demo users in keycloak/olist-realm.json.
	private static final String CUSTOMER2_ID = "ff22e30958c13ffe219db7d711e8f564";

	private static final String SELLER1_ID = "6560211a19b47992c3666cc44a7e94c0";

	/** Keep the image the same as in compose.yaml. */
	@Container
	static final GenericContainer<?> keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.4")
		.withCommand("start-dev", "--import-realm")
		.withEnv("KC_HEALTH_ENABLED", "true")
		.withCopyFileToContainer(MountableFile.forHostPath("keycloak/olist-realm.json"),
				"/opt/keycloak/data/import/olist-realm.json")
		.withExposedPorts(8080, 9000)
		.waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(3)));

	@LocalServerPort
	private int port;

	@Autowired
	private OrderRepository orders;

	@Autowired
	private CustomerRepository customers;

	@Autowired
	private ProductRepository products;

	@Autowired
	private SellerRepository sellers;

	private Order createdOrder;

	private Order processingOrder;

	private Order otherOrder;

	@DynamicPropertySource
	static void issuer(DynamicPropertyRegistry registry) {
		registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", KeycloakSecurityIT::issuerUri);
	}

	@BeforeEach
	void seed() {
		Customer customer2 = customers.save(new Customer(CUSTOMER2_ID, TestData.ADDRESS));
		Customer otherCustomer = customers.save(TestData.customer());
		Seller seller1 = sellers.save(new Seller(SELLER1_ID, TestData.ADDRESS));
		Seller otherSeller = sellers.save(TestData.seller());
		Product product = products.save(TestData.product(null));
		createdOrder = saveOrder(customer2, OrderStatus.CREATED, product, otherSeller);
		processingOrder = saveOrder(customer2, OrderStatus.PROCESSING, product, seller1);
		otherOrder = saveOrder(otherCustomer, OrderStatus.PROCESSING, product, otherSeller);
	}

	@AfterEach
	void deleteData() {
		orders.deleteAll();
		products.deleteAll();
		sellers.deleteAll();
		customers.deleteAll();
	}

	@Test
	void aCustomerReadsOnlyTheirOwnOrders() {
		String token = devToken("customer2");

		get("/api/orders/" + createdOrder.getId(), token).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.customerId").isEqualTo(CUSTOMER2_ID);
		get("/api/orders/" + otherOrder.getId(), token).expectStatus()
			.isNotFound()
			.expectBody()
			.jsonPath("$.type").isEqualTo("urn:olist-order-service:problem:order-not-found");
	}

	@Test
	void aSellerListsOnlyOrdersWithTheirLines() {
		get("/api/orders", devToken("seller1")).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.page.totalElements").isEqualTo(1)
			.jsonPath("$.content.length()").isEqualTo(1)
			.jsonPath("$.content[0].id").isEqualTo(processingOrder.getId());
	}

	@Test
	void aCustomerCannotShipAnOrder() {
		changeStatus(processingOrder, "shipped", devToken("customer2")).expectStatus()
			.isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo("urn:olist-order-service:problem:status-change-not-permitted");
	}

	@Test
	void anAdminApprovesAnOrder() {
		changeStatus(createdOrder, "approved", devToken("admin1")).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo("approved");
	}

	/**
	 * The subject is fixed in the realm file. Idempotency keys belong to it, so the replayer can resume a run after
	 * Keycloak was recreated.
	 */
	@Test
	void theReplayerActsAsAnAdmin() {
		String token = clientCredentialsToken("olist-replayer");

		String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
		assertThat(payload).contains("\"sub\":\"5f0c2a7e-3b1d-4c86-9e52-7a4d1b8f6c30\"");
		changeStatus(createdOrder, "approved", token).expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo("approved");
	}

	@Test
	void aRequestWithoutATokenIsUnauthorized() {
		RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + port)
			.build()
			.get()
			.uri("/api/orders")
			.exchange()
			.expectStatus()
			.isUnauthorized()
			.expectHeader()
			.contentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void aTokenWithAModifiedPayloadIsUnauthorized() {
		String[] parts = devToken("customer2").split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		String forged = payload.replace(CUSTOMER2_ID, otherOrder.getCustomer().getId());
		assertThat(forged).isNotEqualTo(payload);
		String token = parts[0] + "."
				+ Base64.getUrlEncoder().withoutPadding().encodeToString(forged.getBytes(StandardCharsets.UTF_8)) + "."
				+ parts[2];

		assertRejected(token, "signature");
	}

	/** Keycloak's built-in admin-cli client issues valid tokens of the same realm that are not meant for this API. */
	@Test
	void aTokenForAnotherAudienceIsUnauthorized() {
		assertRejected(token("admin-cli", "admin1"), "aud claim");
	}

	private void assertRejected(String token, String reason) {
		get("/api/orders", token).expectStatus()
			.isUnauthorized()
			.expectHeader()
			.value(HttpHeaders.WWW_AUTHENTICATE,
					header -> assertThat(header).startsWith("Bearer").contains("invalid_token").contains(reason));
	}

	private Order saveOrder(Customer customer, OrderStatus status, Product product, Seller seller) {
		Order order = new Order(OrderIds.newId(), customer, status, TestData.PURCHASED_AT, TestData.ADDRESS);
		order.addLine(product, seller, null, TestData.money("10.00"), TestData.money("2.50"));
		return orders.save(order);
	}

	private RestTestClient.ResponseSpec get(String uri, String token) {
		return client(token).get().uri(uri).exchange();
	}

	private RestTestClient.ResponseSpec changeStatus(Order order, String status, String token) {
		return client(token).post()
			.uri("/api/orders/{id}/status-changes", order.getId())
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"status\": \"%s\"}".formatted(status))
			.exchange();
	}

	private RestTestClient client(String token) {
		return RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + port)
			.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.build();
	}

	private static String devToken(String username) {
		return token("olist-dev-cli", username);
	}

	private static String token(String clientId, String username) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "password");
		form.add("client_id", clientId);
		form.add("username", username);
		form.add("password", username + "-dev-only");
		return requestToken(form);
	}

	private static String clientCredentialsToken(String clientId) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "client_credentials");
		form.add("client_id", clientId);
		form.add("client_secret", clientId + "-dev-only");
		return requestToken(form);
	}

	private static String requestToken(MultiValueMap<String, String> form) {
		Map<String, Object> response = RestClient.create()
			.post()
			.uri(issuerUri() + "/protocol/openid-connect/token")
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.body(form)
			.retrieve()
			.body(new ParameterizedTypeReference<>() {
			});
		return (String) response.get("access_token");
	}

	private static String issuerUri() {
		return "http://%s:%d/realms/olist".formatted(keycloak.getHost(), keycloak.getMappedPort(8080));
	}

}
