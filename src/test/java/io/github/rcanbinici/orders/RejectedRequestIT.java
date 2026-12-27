package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * What a client gets when Spring Security's firewall rejects its request. The requests are written to a socket, because
 * HTTP clients repair or refuse them, and MockMvc has no error page to which a wrong handler could forward.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RejectedRequestIT {

	private static final String PROBLEM = "{\"detail\":\"The request path, method or a header is not allowed\","
			+ "\"status\":400,\"title\":\"Malformed request\",\"type\":\"urn:olist-order-service:problem:malformed-request\"}";

	private static final String TOKEN = "admin-token";

	@LocalServerPort
	private int port;

	@LocalManagementPort
	private int managementPort;

	@Autowired
	private MeterRegistry meterRegistry;

	@MockitoBean
	private JwtDecoder jwtDecoder;

	@ParameterizedTest
	@ValueSource(strings = { "GET //api/orders", "GET /api/./orders", "GET /api/%2e%2e/orders", "GET /api/orders;x=1",
			"GET /livez;x=1", "FOO /api/orders" })
	void theMainPortAnswersWithAProblem(String request) throws IOException {
		assertRejected(send(port, request, ""));
	}

	@ParameterizedTest
	@ValueSource(strings = { "GET //actuator/health", "GET /actuator/health;x=1" })
	void theManagementPortAnswersWithAProblem(String request) throws IOException {
		assertRejected(send(managementPort, request, ""));
	}

	@Test
	void aHeaderThatTheFilterChainReadsIsRejectedTheSameWay() throws IOException {
		assertRejected(send(port, "GET /api/orders", "Authorization: Bearer \u0085\r\n"));
	}

	/**
	 * The firewall checks this header only when the controller reads it, so Spring MVC sees the exception. Without a
	 * handler of its own, it would answer 500 like any unexpected error.
	 */
	@Test
	void aHeaderThatOnlyTheControllerReadsIsRejectedBySpringMvc() throws IOException {
		given(jwtDecoder.decode(TOKEN)).willReturn(Jwt.withTokenValue(TOKEN)
			.header("alg", "none")
			.subject("admin")
			.claim("realm_access", Map.of("roles", List.of("ADMIN")))
			.build());

		assertRejected(send(port, "POST /api/orders", "Authorization: Bearer " + TOKEN + "\r\nIdempotency-Key: \u0085\r\n"
				+ "Content-Type: application/json\r\nContent-Length: 2\r\n", "{}"));
	}

	@Test
	void theMetricsShowTheRejection() throws IOException {
		send(port, "GET //api/orders", "");

		// The request is counted after its response was sent.
		await().atMost(Duration.ofSeconds(5))
			.untilAsserted(() -> assertThat(meterRegistry.find("http.server.requests")
				.tags("exception", "RequestRejectedException", "status", "400")
				.timer()).isNotNull());
	}

	/** The whole body is compared, so nothing of the rejected request can be in it. */
	private static void assertRejected(String response) {
		assertThat(response).startsWith("HTTP/1.1 400").containsIgnoringCase("\r\nContent-Type: application/problem+json");
		assertThat(response.substring(response.indexOf("\r\n\r\n"))).contains(PROBLEM);
	}

	private static String send(int port, String request, String headers) throws IOException {
		return send(port, request, headers, "");
	}

	private static String send(int port, String request, String headers, String body) throws IOException {
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(10_000);
			socket.getOutputStream()
				.write((request + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + headers + "\r\n" + body)
					.getBytes(StandardCharsets.ISO_8859_1));
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
