package io.github.rcanbinici.replayer;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Gets access tokens with the client credentials grant and keeps the current one until shortly before it expires. */
class AccessTokens {

	static final String CLIENT_ID = "olist-replayer";

	/** Also covers a clock that is a little behind Keycloak's. */
	private static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(30);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final URI tokenUrl;

	private final String clientSecret;

	private final RetryingHttp http;

	private final Time time;

	private String token;

	private Instant renewAt;

	AccessTokens(URI tokenUrl, String clientSecret, RetryingHttp http, Time time) {
		this.tokenUrl = tokenUrl;
		this.clientSecret = clientSecret;
		this.http = http;
		this.time = time;
	}

	synchronized String get() throws InterruptedException {
		if (token == null || !time.now().isBefore(renewAt)) {
			request();
		}
		return token;
	}

	/** Forgets a token that the service rejected, unless another worker has already replaced it. */
	synchronized void reject(String rejected) {
		if (rejected.equals(token)) {
			token = null;
		}
	}

	private void request() throws InterruptedException {
		String form = "grant_type=client_credentials&client_id=" + CLIENT_ID + "&client_secret="
				+ URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);
		Instant requestedAt = time.now();
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(tokenUrl)
			.timeout(Duration.ofSeconds(30))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(form))
			.build());
		JsonNode body = parse(response.body());
		if (response.statusCode() != 200) {
			throw new ReplayException("%s gave no token for the client %s: %d %s. Is %s right?".formatted(tokenUrl,
					CLIENT_ID, response.statusCode(), body.path("error").asString(""), Replayer.SECRET_VARIABLE));
		}
		token = body.path("access_token").asString();
		renewAt = requestedAt.plusSeconds(body.path("expires_in").asLong()).minus(RENEW_BEFORE_EXPIRY);
	}

	private JsonNode parse(String body) {
		try {
			return JSON.readTree(body);
		}
		catch (JacksonException ex) {
			// Without the cause: its message could quote the answer, and with it a token.
			throw new ReplayException("%s did not answer with JSON".formatted(tokenUrl));
		}
	}

}
