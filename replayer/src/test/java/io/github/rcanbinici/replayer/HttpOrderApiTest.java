package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;

import io.github.rcanbinici.replayer.StubServer.Answer;
import io.github.rcanbinici.replayer.StubServer.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HttpOrderApiTest {

	private static final String KEY = "key-1";

	private static final OrderApi.NewOrder ORDER = OrderApi.NewOrder
		.copyOf(TestOrders.order("a", OrderStatus.CREATED, 0, null, null, null));

	private static final Answer CREATED = Answer.of(201, "{\"id\": \"new-1\", \"status\": \"created\"}");

	private static final Answer STILL_CREATED = Answer.of(200, CREATED.body());

	private static final Answer CHANGED = Answer.of(200, "{\"id\": \"new-1\", \"status\": \"approved\"}");

	private static final Answer CONFLICT = Answer.problem(409, "illegal-status-transition");

	private final FakeTime time = new FakeTime();

	private final HttpClient client = HttpClient.newHttpClient();

	private StubServer server;

	private HttpOrderApi api;

	@BeforeEach
	void start() throws IOException {
		server = new StubServer();
		RetryingHttp http = new RetryingHttp(client, RateLimit.none(time), time);
		api = new HttpOrderApi(server.url(), new AccessTokens(server.tokenUrl(), "s&cret", http, time), http, time);
	}

	@AfterEach
	void stop() {
		client.close();
		server.close();
	}

	@Test
	void createsAnOrder() throws InterruptedException {
		server.apiAnswers(CREATED);

		assertThat(api.create(KEY, ORDER)).isEqualTo(new OrderApi.Created("new-1", false));

		assertThat(server.tokenRequests).singleElement()
			.extracting(Request::body)
			.isEqualTo("grant_type=client_credentials&client_id=olist-replayer&client_secret=s%26cret");
		Request request = server.apiRequests.getFirst();
		assertThat(request.method() + " " + request.path()).isEqualTo("POST /api/orders");
		assertThat(request.authorization()).isEqualTo("Bearer token-1");
		assertThat(request.idempotencyKey()).isEqualTo(KEY);
		assertThat(request.body()).isEqualTo(("{\"customerId\":\"customer-of-a\","
				+ "\"lines\":[{\"productId\":\"%s\",\"sellerId\":\"%s\",\"price\":10.00,\"freightValue\":2.50}],"
				+ "\"payments\":[{\"type\":\"credit_card\",\"installments\":1,\"amount\":12.50}]}")
			.formatted("p".repeat(32), "s".repeat(32)));
	}

	@Test
	void aTokenIsReusedUntilShortlyBeforeItExpires() throws InterruptedException {
		server.apiAnswers(_ -> CREATED);

		api.create(KEY, ORDER);
		time.advance(Duration.ofSeconds(269));
		api.create(KEY, ORDER);
		assertThat(server.tokenRequests).hasSize(1);

		time.advance(Duration.ofSeconds(1));
		api.create(KEY, ORDER);
		assertThat(server.tokenRequests).hasSize(2);
		assertThat(server.apiRequests.getLast().authorization()).isEqualTo("Bearer token-2");
	}

	@Test
	void a401IsAnsweredWithOneNewToken() throws InterruptedException {
		server.apiAnswers(Answer.problem(401, "unauthorized"), CREATED);

		assertThat(api.create(KEY, ORDER)).isInstanceOf(OrderApi.Created.class);
		assertThat(server.apiRequests).extracting(Request::authorization)
			.containsExactly("Bearer token-1", "Bearer token-2");

		server.apiAnswers(_ -> Answer.problem(401, "unauthorized"));
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> api.create(KEY, ORDER))
			.withMessageContaining("401");
		assertThat(server.apiRequests).hasSize(4);
	}

	@Test
	void aWrongSecretStopsTheReplayWithoutShowingIt() {
		server.keycloakAnswers(_ -> Answer.of(401, "{\"error\": \"unauthorized_client\"}"));

		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> api.create(KEY, ORDER))
			.withMessageContaining("unauthorized_client")
			.withMessageContaining("REPLAYER_CLIENT_SECRET")
			.withMessageNotContaining("cret&")
			.withMessageNotContaining("s&cret");
		assertThat(server.apiRequests).isEmpty();
	}

	@Test
	void temporaryErrorsAreRetriedWithTheSameKey() throws InterruptedException {
		server.apiAnswers(Answer.problem(503, "service-unavailable"), Answer.LOST, Answer.of(429, ""),
				new Answer(201, CREATED.body(), true));

		assertThat(api.create(KEY, ORDER)).isEqualTo(new OrderApi.Created("new-1", true));

		assertThat(server.apiRequests).hasSize(4).allMatch(request -> request.idempotencyKey().equals(KEY));
		assertThat(server.apiRequests).extracting(Request::body).containsOnly(server.apiRequests.getFirst().body());
		assertThat(time.elapsed()).isEqualTo(Duration.ofMillis(500 + 1_000 + 2_000));
	}

	@Test
	void theReplayStopsAfterTheLastAttempt() {
		server.apiAnswers(_ -> Answer.problem(503, "service-unavailable"));

		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> api.create(KEY, ORDER))
			.withMessageContaining("failed 8 times")
			.withMessageContaining("503");
		assertThat(server.apiRequests).hasSize(8);
	}

	@ParameterizedTest
	@CsvSource({ "400, validation-failed", "403, forbidden", "404, not-found", "422, payment-total-mismatch" })
	void anOrderTheServiceRejectsIsReportedWithTheProblemType(int status, String name) throws InterruptedException {
		server.apiAnswers(Answer.problem(status, name));

		assertThat(api.create(KEY, ORDER))
			.isEqualTo(new OrderApi.Rejected("urn:olist-order-service:problem:" + name));
		assertThat(server.apiRequests).hasSize(1);
	}

	@Test
	void changesTheStatus() throws InterruptedException {
		server.apiAnswers(CHANGED);

		api.changeStatus("new-1", OrderStatus.APPROVED);

		Request request = server.apiRequests.getFirst();
		assertThat(request.method() + " " + request.path()).isEqualTo("POST /api/orders/new-1/status-changes");
		assertThat(request.body()).isEqualTo("{\"status\":\"approved\"}");
	}

	@Test
	void aConflictIsFineIfTheOrderAlreadyHasTheStatus() throws InterruptedException {
		server.apiAnswers(Answer.LOST, CONFLICT, CHANGED);

		api.changeStatus("new-1", OrderStatus.APPROVED);

		assertThat(server.apiRequests).extracting(request -> request.method() + " " + request.path())
			.containsExactly("POST /api/orders/new-1/status-changes", "POST /api/orders/new-1/status-changes",
					"GET /api/orders/new-1");
	}

	@Test
	void anyOtherConflictIsRetried() throws InterruptedException {
		server.apiAnswers(CONFLICT, STILL_CREATED, CHANGED);

		api.changeStatus("new-1", OrderStatus.APPROVED);
		assertThat(server.apiRequests).extracting(Request::method).containsExactly("POST", "GET", "POST");

		server.apiAnswers(request -> request.method().equals("GET") ? STILL_CREATED : CONFLICT);
		assertThatExceptionOfType(ReplayException.class)
			.isThrownBy(() -> api.changeStatus("new-1", OrderStatus.SHIPPED))
			.withMessageContaining("409")
			.withMessageContaining("illegal-status-transition");
	}

	@Test
	void aRejectedStatusChangeStopsTheReplay() {
		server.apiAnswers(Answer.problem(404, "order-not-found"));

		assertThatExceptionOfType(ReplayException.class)
			.isThrownBy(() -> api.changeStatus("new-1", OrderStatus.APPROVED))
			.withMessageContaining("order-not-found");
	}

}
