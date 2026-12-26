package io.github.rcanbinici.orders.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import io.github.rcanbinici.orders.order.application.Actor;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.Role;
import io.github.rcanbinici.orders.shared.security.SecurityConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Tokens go through the decoder that Spring Boot configures from the issuer, as in production. Other tests replace that
 * decoder, and Keycloak's tokens always have a subject, so a small server takes the place of Keycloak here.
 */
@WebMvcTest(OrderController.class)
@Import(SecurityConfiguration.class)
class TokenSubjectTest {

	private static final String ORDER_ID = "a".repeat(32);

	private static final RSAKey KEY = rsaKey();

	private static final JwtEncoder TOKENS = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(KEY)));

	private static final HttpServer ISSUER = startIssuer();

	private final MockMvcTester mvc;

	@MockitoBean
	private OrderService orderService;

	@Autowired
	TokenSubjectTest(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	@DynamicPropertySource
	static void issuer(DynamicPropertyRegistry registry) {
		registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", TokenSubjectTest::issuerUri);
	}

	@AfterAll
	static void stopIssuer() {
		ISSUER.stop(0);
	}

	@Test
	void aTokenWithoutASubjectIsInvalid() {
		for (Map<String, Object> subject : List.<Map<String, Object>>of(Map.of(), Map.of("sub", ""),
				Map.of("sub", " "))) {
			MvcTestResult result = getOrder(subject);

			assertThat(result).as("claims %s", subject)
				.hasStatus(HttpStatus.UNAUTHORIZED)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
			assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).contains("invalid_token",
					"sub claim");
		}
		then(orderService).shouldHaveNoInteractions();

		assertThat(getOrder(Map.of("sub", "user"))).hasStatusOk();
		then(orderService).should().get(new Actor("user", Set.of(Role.ADMIN), null, null), ORDER_ID);
	}

	private MvcTestResult getOrder(Map<String, Object> subject) {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.issuer(issuerUri())
			.audience(List.of("olist-order-service"))
			.issuedAt(now)
			.expiresAt(now.plusSeconds(600))
			.claim("realm_access", Map.of("roles", List.of("ADMIN")))
			.claims(all -> all.putAll(subject))
			.build();
		String token = TOKENS.encode(JwtEncoderParameters.from(claims)).getTokenValue();
		return mvc.get()
			.uri("/api/orders/" + ORDER_ID)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.exchange();
	}

	private static String issuerUri() {
		return "http://localhost:" + ISSUER.getAddress().getPort();
	}

	/** Serves what the decoder reads from an issuer: where its public keys are, and the keys. */
	private static HttpServer startIssuer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
			String issuer = "http://localhost:" + server.getAddress().getPort();
			serve(server, "/.well-known/openid-configuration",
					"{\"issuer\": \"%s\", \"jwks_uri\": \"%s/keys\"}".formatted(issuer, issuer));
			serve(server, "/keys", new JWKSet(KEY).toString());
			server.start();
			return server;
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static void serve(HttpServer server, String path, String json) {
		byte[] body = json.getBytes(StandardCharsets.UTF_8);
		server.createContext(path, exchange -> {
			try (exchange) {
				exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
			}
		});
	}

	private static RSAKey rsaKey() {
		try {
			return new RSAKeyGenerator(2048).keyID("test").generate();
		}
		catch (JOSEException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
