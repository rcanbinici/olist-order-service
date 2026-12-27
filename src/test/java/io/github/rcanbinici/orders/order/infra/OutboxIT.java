package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import io.github.rcanbinici.orders.EventReader;
import io.github.rcanbinici.orders.EventSchemas;
import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.application.Actor;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.Role;
import io.github.rcanbinici.orders.order.domain.OrderIds;
import io.github.rcanbinici.orders.order.domain.OrderRepository;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Writing, publishing and deleting events. The schedule is off: each test runs the relay when it needs it. */
@SpringBootTest(properties = "orders.outbox.relay.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OutboxIT {

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private OrderService orderService;

	@Autowired
	private OutboxRelay relay;

	@Autowired
	private OutboxCleanup cleanup;

	@Autowired
	private OutboxBacklog backlog;

	@MockitoSpyBean
	private OutboxRepository outbox;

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

	@Autowired
	private KafkaConnectionDetails kafka;

	@Autowired
	private MeterRegistry meters;

	private Customer customer;

	private Product product;

	private Seller seller;

	@BeforeEach
	void seed() {
		customer = customers.save(TestData.customer());
		product = products.save(TestData.product(null));
		seller = sellers.save(TestData.seller());
	}

	@AfterEach
	void deleteData() {
		orders.deleteAll();
		products.deleteAll();
		sellers.deleteAll();
		customers.deleteAll();
		jdbc.update("DELETE FROM outbox_event");
	}

	/** Validates the text that comes back from the database, because jsonb changes it. */
	@Test
	void everyChangeStoresAValidEventWithTheNewVersion() {
		String orderId = createOrder();
		changeStatus(orderId, "approved");
		changeStatus(orderId, "invoiced");

		List<String> payloads = storedPayloads(orderId);

		assertThat(payloads).hasSize(3).allSatisfy(EventSchemas::assertValid);
		List<JsonNode> events = payloads.stream().map(OutboxIT::json).toList();
		assertThat(events).extracting(event -> event.path("eventType").asString())
			.containsExactly("OrderCreated", "OrderStatusChanged", "OrderStatusChanged");
		assertThat(events).extracting(event -> event.path("orderVersion").asLong()).containsExactly(0L, 1L, 2L);
		assertThat(events.get(2).path("data").path("previousStatus").asString()).isEqualTo("approved");
		assertThat(events.get(2).path("data").path("newStatus").asString()).isEqualTo("invoiced");
		assertThat(orders.findById(orderId).orElseThrow().getVersion()).isEqualTo(2);
	}

	/** The real clock is finer than the database, so a time that is not cut to microseconds would differ here. */
	@Test
	void theTimesInTheEventsEqualTheTimesInTheApi() {
		String orderId = createOrder();
		changeStatus(orderId, "approved");

		JsonNode order = body(mvc.get().uri("/api/orders/" + orderId).with(admin()).exchange(), 200);
		List<JsonNode> events = storedPayloads(orderId).stream().map(OutboxIT::json).toList();

		String purchasedAt = order.path("purchasedAt").asString();
		assertThat(purchasedAt).isNotEmpty();
		assertThat(events.get(0).path("data").path("purchasedAt").asString()).isEqualTo(purchasedAt);
		assertThat(events.get(0).path("occurredAt").asString()).isEqualTo(purchasedAt);
		String approvedAt = order.path("approvedAt").asString();
		assertThat(approvedAt).isNotEmpty();
		assertThat(events.get(1).path("data").path("changedAt").asString()).isEqualTo(approvedAt);
		assertThat(events.get(1).path("occurredAt").asString()).isEqualTo(approvedAt);
	}

	@Test
	void aChangeThatFailsAfterTheOutboxWriteLeavesNoEvent() {
		String orderId = createOrder();
		Counter approvals = meters.get("orders.status.changes").tag("status", "approved").counter();
		double approvalsBefore = approvals.count();

		assertThatIllegalStateException().isThrownBy(() -> transaction.executeWithoutResult(status -> {
			orderService.changeStatus(ADMIN, orderId, OrderStatus.APPROVED);
			assertThat(storedPayloads(orderId)).hasSize(2);
			throw new IllegalStateException("after the outbox write");
		}));

		assertThat(approvals.count()).as("a change that is rolled back is not counted").isEqualTo(approvalsBefore);
		assertThat(storedPayloads(orderId)).hasSize(1);
		assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.CREATED);
	}

	@Test
	void aRejectedRequestWritesNoEvent() {
		String orderId = createOrder();
		var owner = caller("CUSTOMER", Map.of("customer_id", customer.getId()));
		var stranger = caller("CUSTOMER", Map.of("customer_id", OrderIds.newId()));

		assertThat(postStatus(orderId, "delivered", admin())).hasStatus(409);
		assertThat(postStatus(orderId, "approved", owner)).hasStatus(403);
		assertThat(postStatus(orderId, "canceled", stranger)).hasStatus(404);
		assertThat(postOrder("99.99")).hasStatus(422);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event", Long.class)).isEqualTo(1);
	}

	@Test
	void consumersGetTheStoredTextAndEveryEventIsMarked() {
		String orderId = createOrder();
		changeStatus(orderId, "approved");
		assertThat(unpublishedGauge()).isEqualTo(2);

		assertThat(relay.publishBatch()).isTrue();

		List<ConsumerRecord<String, String>> records = published(orderId);
		assertThat(records).extracting(ConsumerRecord::value).isEqualTo(storedPayloads(orderId));
		assertThat(records).extracting(ConsumerRecord::value).allSatisfy(EventSchemas::assertValid);
		assertThat(unpublishedGauge()).isZero();
	}

	/** As if the application died after Kafka acknowledged the events and before the commit. */
	@Test
	void eventsThatWereSentButNotMarkedAreSentAgain() {
		String first = createOrder();
		changeStatus(first, "approved");
		String second = createOrder();
		doThrow(new IllegalStateException("crash")).doCallRealMethod().when(outbox).markPublished(any(), any());

		// Spring translates exceptions of a repository, so only the message is the original one.
		assertThatException().isThrownBy(relay::publishBatch).withMessage("crash");
		assertThat(outbox.findBacklog().events()).isEqualTo(3);
		assertThat(relay.publishBatch()).isTrue();

		assertThat(outbox.findBacklog().events()).isZero();
		for (String orderId : List.of(first, second)) {
			List<String> stored = storedPayloads(orderId);
			List<String> received = published(orderId).stream().map(ConsumerRecord::value).toList();
			// Every event is there twice, and without the repetitions they are complete and in order.
			assertThat(received).hasSize(2 * stored.size());
			assertThat(received.stream().distinct()).isEqualTo(stored);
		}
	}

	@Test
	void nothingIsSentWhileAnotherInstanceHoldsTheLock() {
		String orderId = createOrder();

		transaction.executeWithoutResult(status -> {
			assertThat(tryLock()).isTrue();
			// In another thread, because in this one the relay would join the transaction that has the lock.
			assertThat(CompletableFuture.supplyAsync(relay::publishBatch).join()).isTrue();
		});

		assertThat(outbox.findBacklog().events()).isEqualTo(1);
		assertThat(published(orderId)).isEmpty();
		relay.publishBatch();
		assertThat(published(orderId)).hasSize(1);
	}

	/** Without one transaction around the whole batch, the lock would be free again before the events are marked. */
	@Test
	void theRelayHoldsTheLockUntilItsEventsAreMarked() {
		createOrder();
		CompletableFuture<Boolean> lockWasFree = new CompletableFuture<>();
		doAnswer(call -> {
			lockWasFree.complete(tryLockInAnotherTransaction());
			return call.callRealMethod();
		}).when(outbox).markPublished(any(), any());

		relay.publishBatch();

		assertThat(lockWasFree).isCompletedWithValue(false);
		assertThat(tryLockInAnotherTransaction()).isTrue();
	}

	/** This is why the relay does not remember the last published id. */
	@Test
	void anEventThatCommitsAfterALaterOneIsNotSkipped() {
		String slow = createOrder();
		String fast = createOrder();
		relay.publishBatch();

		transaction.executeWithoutResult(status -> {
			orderService.changeStatus(ADMIN, slow, OrderStatus.APPROVED);
			CompletableFuture.runAsync(() -> {
				orderService.changeStatus(ADMIN, fast, OrderStatus.APPROVED);
				relay.publishBatch();
			}).join();
			assertThat(published(fast)).hasSize(2);
		});
		relay.publishBatch();

		assertThat(published(slow)).hasSize(2);
		assertThat(outbox.findBacklog().events()).isZero();
	}

	@Test
	void theBacklogHasTheOldestUnpublishedEvent() {
		assertThat(outbox.findBacklog()).isEqualTo(new OutboxRepository.Backlog(0, null));
		Instant published = Instant.parse("2026-01-15T10:00:00Z");
		insertEvents(1, "published", published);
		insertEvents(2, "unpublished", null);
		jdbc.update("UPDATE outbox_event SET created_at = '2026-01-15T09:00:00Z' WHERE aggregate_id = 'published'");
		jdbc.update("UPDATE outbox_event SET created_at = '2026-01-15T11:00:00.123456Z' WHERE aggregate_id = 'unpublished'");
		insertEvents(1, "newer", null);
		jdbc.update("UPDATE outbox_event SET created_at = '2026-01-15T12:00:00Z' WHERE aggregate_id = 'newer'");

		assertThat(outbox.findBacklog())
			.isEqualTo(new OutboxRepository.Backlog(3, Instant.parse("2026-01-15T11:00:00.123456Z")));
	}

	@Test
	void cleanupDeletesOnlyEventsPublishedBeforeTheRetention() {
		Instant now = Instant.now();
		insertEvents(OutboxCleanup.BATCH_SIZE + 1, "old", now.minus(Duration.ofDays(8)));
		insertEvents(1, "recent", now.minus(Duration.ofDays(6)));
		insertEvents(1, "unpublished", null);

		cleanup.deleteOldEvents();

		assertThat(jdbc.queryForList("SELECT aggregate_id FROM outbox_event ORDER BY id", String.class))
			.containsExactly("recent", "unpublished");
	}

	private void insertEvents(int count, String aggregateId, Instant publishedAt) {
		jdbc.update("""
				INSERT INTO outbox_event (event_id, aggregate_id, event_type, payload, created_at, published_at)
				SELECT gen_random_uuid(), ?, 'Test', '{}', now() - interval '30 days', CAST(? AS timestamptz)
				FROM generate_series(1, ?)
				""", aggregateId, publishedAt == null ? null : publishedAt.toString(), count);
	}

	private boolean tryLockInAnotherTransaction() {
		return CompletableFuture.supplyAsync(() -> transaction.execute(status -> tryLock())).join();
	}

	private boolean tryLock() {
		return jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, OutboxRepository.RELAY_LOCK);
	}

	private double unpublishedGauge() {
		backlog.refresh();
		return meters.get("orders.outbox.unpublished").gauge().value();
	}

	private List<String> storedPayloads(String orderId) {
		return jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE aggregate_id = ? ORDER BY id",
				String.class, orderId);
	}

	private List<ConsumerRecord<String, String>> published(String orderId) {
		try (EventReader reader = new EventReader(kafka)) {
			return reader.readOrder(orderId);
		}
	}

	private String createOrder() {
		return body(postOrder("12.50"), 201).path("id").asString();
	}

	private MvcTestResult postOrder(String amount) {
		return mvc.post()
			.uri("/api/orders")
			.with(admin())
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{
					  "customerId": "%s",
					  "lines": [{"productId": "%s", "sellerId": "%s", "price": 10, "freightValue": 2.5}],
					  "payments": [{"type": "credit_card", "installments": 1, "amount": %s}]
					}
					""".formatted(customer.getId(), product.getId(), seller.getId(), amount))
			.exchange();
	}

	private void changeStatus(String orderId, String status) {
		assertThat(postStatus(orderId, status, admin())).hasStatusOk();
	}

	private MvcTestResult postStatus(String orderId, String status, JwtRequestPostProcessor caller) {
		return mvc.post()
			.uri("/api/orders/" + orderId + "/status-changes")
			.with(caller)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\": \"%s\"}".formatted(status))
			.exchange();
	}

	private static JsonNode body(MvcTestResult result, int expectedStatus) {
		assertThat(result).hasStatus(expectedStatus);
		return json(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
	}

	private static JsonNode json(String text) {
		return JsonMapper.shared().readTree(text);
	}

	private static JwtRequestPostProcessor admin() {
		return caller("ADMIN", Map.of());
	}

	private static JwtRequestPostProcessor caller(String role, Map<String, Object> claims) {
		return jwt().jwt(token -> token.subject("user").claims(all -> all.putAll(claims)))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

}
