package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the main port and the management port answer, and which metrics Prometheus gets. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics // tests export no metrics by default
@Import(TestcontainersConfiguration.class)
class MonitoringIT {

	private static final Path DASHBOARD = Path.of("monitoring/grafana/dashboards/olist-order-service.json");

	/**
	 * Series that Prometheus itself creates for every target, so the service cannot export them. Add only such series here:
	 * nothing checks that these exist.
	 */
	private static final Set<String> CREATED_BY_PROMETHEUS = Set.of("up");

	private static final String TOKEN = "admin-token";

	private static final String UNKNOWN_ORDER = "0123456789abcdef0123456789abcdef";

	@LocalServerPort
	private int port;

	@LocalManagementPort
	private int managementPort;

	@MockitoBean
	private JwtDecoder jwtDecoder;

	private RestTestClient api;

	private RestTestClient management;

	@BeforeEach
	void createClients() {
		given(jwtDecoder.decode(TOKEN)).willReturn(Jwt.withTokenValue(TOKEN)
			.header("alg", "none")
			.subject("admin")
			.claim("realm_access", Map.of("roles", List.of("ADMIN")))
			.build());
		api = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
		management = RestTestClient.bindToServer().baseUrl("http://localhost:" + managementPort).build();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/livez", "/readyz" })
	void theMainPortAnswersTheProbesWithoutDetails(String path) {
		api.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("{\"status\":\"UP\"}");
	}

	/** 401 and not 404: the filter chain denies every path it does not know before anything looks for a handler. */
	@ParameterizedTest
	@ValueSource(strings = { "/actuator", "/actuator/health", "/actuator/prometheus" })
	void theMainPortHasNoActuator(String path) {
		api.get().uri(path).exchange().expectStatus().isUnauthorized();
		api.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN).exchange().expectStatus().isForbidden();
	}

	@Test
	void theManagementPortShowsHealthDetailsWithoutAToken() {
		management.get()
			.uri("/actuator/health")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.status")
			.isEqualTo("UP")
			.jsonPath("$.components.db.details.database")
			.isEqualTo("PostgreSQL");
	}

	@Test
	void theManagementPortExposesNothingElse() {
		management.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
		management.get().uri("/api/orders").exchange().expectStatus().isUnauthorized();
	}

	@Test
	void prometheusGetsTheMetricsOfTheServiceWithoutAToken() {
		assertThat(scrape().lines()).contains(
				"orders_placed_total{application=\"olist-order-service\"} 0.0",
				"orders_idempotency_replays_total{application=\"olist-order-service\"} 0.0",
				"orders_idempotency_key_reuses_total{application=\"olist-order-service\"} 0.0",
				"orders_status_changes_total{application=\"olist-order-service\",status=\"approved\"} 0.0",
				"orders_outbox_published_total{application=\"olist-order-service\"} 0.0",
				"orders_outbox_publish_failures_total{application=\"olist-order-service\",stage=\"send\"} 0.0",
				"orders_outbox_publish_failures_total{application=\"olist-order-service\",stage=\"topic\"} 0.0");
		await().atMost(Duration.ofSeconds(15))
			.untilAsserted(() -> assertThat(scrape().lines()).contains(
					"orders_outbox_unpublished{application=\"olist-order-service\"} 0.0",
					"orders_outbox_oldest_age_seconds{application=\"olist-order-service\"} 0.0"));
	}

	@Test
	void requestsAreMeasuredByTheTemplateOfTheirUriAndReadsByTheCache() {
		readUnknownOrder();

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
			String metrics = scrape();
			assertThat(metrics.lines()).anySatisfy(line -> assertThat(line)
				.startsWith("http_server_requests_seconds_bucket{")
				.contains("uri=\"/api/orders/{id}\"", "status=\"404\"", "le=\""));
			assertThat(metrics).doesNotContain(UNKNOWN_ORDER);
			assertThat(metrics.lines()).anySatisfy(line -> assertThat(line).startsWith("cache_gets_total{")
				.contains("name=\"orderDetails\"", "result=\"miss\"")
				.doesNotEndWith(" 0.0"));
		});
	}

	/** Otherwise a renamed metric would leave an empty panel that nobody notices. */
	@Test
	void everyMetricOfTheDashboardExists() throws IOException {
		Set<String> used = metricsOfDashboard();
		assertThat(used).hasSizeGreaterThan(10).contains("orders_outbox_unpublished", "jvm_gc_pause_seconds_sum")
			.containsAll(CREATED_BY_PROMETHEUS);
		used.removeAll(CREATED_BY_PROMETHEUS);
		readUnknownOrder(); // the metrics of requests appear with the first request
		System.gc(); // and those of the garbage collector with the first collection

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(exportedMetrics()).containsAll(used));
	}

	private void readUnknownOrder() {
		api.get()
			.uri("/api/orders/" + UNKNOWN_ORDER)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
			.exchange()
			.expectStatus()
			.isNotFound();
	}

	private String scrape() {
		return management.get()
			.uri("/actuator/prometheus")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(String.class)
			.returnResult()
			.getResponseBody();
	}

	private Set<String> exportedMetrics() {
		return scrape().lines()
			.filter(line -> !line.startsWith("#"))
			.map(line -> line.split("[{ ]", 2)[0])
			.collect(Collectors.toSet());
	}

	private static Set<String> metricsOfDashboard() throws IOException {
		JsonNode dashboard = JsonMapper.shared().readTree(DASHBOARD.toFile());
		Set<String> metrics = new TreeSet<>();
		for (JsonNode query : dashboard.findValues("expr")) {
			metrics.addAll(metricsOf(query.asString()));
		}
		return metrics;
	}

	/** Enough PromQL for the dashboard: what is left without labels, ranges and functions are the metrics. */
	private static Set<String> metricsOf(String query) {
		String names = query.replaceAll("\"[^\"]*\"", "")
			.replaceAll("\\{[^}]*}", " ")
			.replaceAll("\\[[^]]*]", " ")
			.replaceAll("\\b(by|without)\\s*\\([^)]*\\)", " ")
			.replaceAll("\\b(or|and|unless)\\b", " ");
		Set<String> metrics = Pattern.compile("\\b[a-z_][a-z0-9_]*\\b(?!\\s*\\()")
			.matcher(names)
			.results()
			.map(match -> match.group())
			.collect(Collectors.toSet());
		assertThat(metrics).as("metrics in %s", query).isNotEmpty();
		return metrics;
	}

}
