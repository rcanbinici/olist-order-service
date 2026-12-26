package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Pauses PostgreSQL while the application is running, so no other test may use this context. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		// Their own values also give this test its own containers.
		"spring.datasource.hikari.connection-timeout=5000", "orders.outbox.relay.enabled=false" })
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class DatabaseOutageIT {

	private static final String UNPUBLISHED = "orders_outbox_unpublished{application=\"olist-order-service\"} ";

	private static final String OLDEST_AGE = "orders_outbox_oldest_age_seconds{application=\"olist-order-service\"} ";

	@LocalServerPort
	private int port;

	@LocalManagementPort
	private int managementPort;

	@Autowired
	private PostgreSQLContainer postgresContainer;

	@Test
	void metricsStayAvailableWithoutTheDatabase() {
		await().atMost(Duration.ofSeconds(15)).until(() -> scrape().contains(UNPUBLISHED + "0.0"));
		assertProbe("/readyz", HttpStatus.OK, "UP");

		postgresContainer.getDockerClient().pauseContainerCmd(postgresContainer.getContainerId()).exec();
		try {
			await().atMost(Duration.ofSeconds(40)).until(() -> scrape().contains(UNPUBLISHED + "NaN"));

			Instant start = Instant.now();
			String metrics = scrape();
			// Much less than the 5 seconds a query would wait for a connection.
			assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(2));
			assertThat(metrics).contains("jvm_memory_used_bytes{", "http_server_requests_seconds_count{",
					OLDEST_AGE + "NaN");

			assertProbe("/readyz", HttpStatus.SERVICE_UNAVAILABLE, "DOWN");
			// A restart would not bring the database back.
			assertProbe("/livez", HttpStatus.OK, "UP");
		}
		finally {
			postgresContainer.getDockerClient().unpauseContainerCmd(postgresContainer.getContainerId()).exec();
		}

		await().atMost(Duration.ofSeconds(40)).until(() -> scrape().contains(UNPUBLISHED + "0.0"));
		assertProbe("/readyz", HttpStatus.OK, "UP");
	}

	private void assertProbe(String path, HttpStatus status, String expected) {
		RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + port)
			.build()
			.get()
			.uri(path)
			.exchange()
			.expectStatus()
			.isEqualTo(status)
			.expectBody()
			.jsonPath("$.status")
			.isEqualTo(expected);
	}

	private String scrape() {
		return RestTestClient.bindToServer()
			.baseUrl("http://localhost:" + managementPort)
			.build()
			.get()
			.uri("/actuator/prometheus")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(String.class)
			.returnResult()
			.getResponseBody();
	}

}
