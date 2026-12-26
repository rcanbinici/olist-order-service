package io.github.rcanbinici.replayer;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class HttpOrderApi implements OrderApi {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final String ordersUrl;

	private final AccessTokens tokens;

	private final RetryingHttp http;

	private final Time time;

	HttpOrderApi(URI apiUrl, AccessTokens tokens, RetryingHttp http, Time time) {
		this.ordersUrl = apiUrl.toString().replaceAll("/+$", "") + "/api/orders";
		this.tokens = tokens;
		this.http = http;
		this.time = time;
	}

	@Override
	public Creation create(String idempotencyKey, NewOrder order) throws InterruptedException {
		HttpResponse<String> response = send(post(ordersUrl, order).header("Idempotency-Key", idempotencyKey));
		return switch (response.statusCode()) {
			case 201 -> new Created(field(response, "id"),
					response.headers().firstValue("Idempotent-Replayed").orElse("").equals("true"));
			case 400, 403, 404, 422 -> new Rejected(problemType(response));
			default -> throw unexpected(response);
		};
	}

	@Override
	public void changeStatus(String orderId, OrderStatus status) throws InterruptedException {
		String orderUrl = ordersUrl + "/" + orderId;
		HttpResponse<String> response = null;
		for (int attempt = 1; attempt <= RetryingHttp.MAX_ATTEMPTS; attempt++) {
			if (attempt > 1) {
				time.sleep(RetryingHttp.waitBefore(attempt));
			}
			response = send(post(orderUrl + "/status-changes", Map.of("status", status)));
			if (response.statusCode() == 200) {
				return;
			}
			if (response.statusCode() != 409) {
				throw unexpected(response);
			}
			// An earlier request may have changed the status although its answer got lost.
			if (currentStatus(orderUrl).equals(status.getValue())) {
				return;
			}
		}
		throw unexpected(response);
	}

	private String currentStatus(String orderUrl) throws InterruptedException {
		HttpResponse<String> response = send(request(orderUrl).GET());
		if (response.statusCode() != 200) {
			throw unexpected(response);
		}
		return field(response, "status");
	}

	/** After a 401, tries once more with a new token. */
	private HttpResponse<String> send(HttpRequest.Builder request) throws InterruptedException {
		String token = tokens.get();
		HttpResponse<String> response = http.send(request.setHeader("Authorization", "Bearer " + token).build());
		if (response.statusCode() == 401) {
			tokens.reject(token);
			response = http.send(request.setHeader("Authorization", "Bearer " + tokens.get()).build());
		}
		return response;
	}

	private static HttpRequest.Builder post(String url, Object body) {
		return request(url).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
	}

	private static HttpRequest.Builder request(String url) {
		return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
	}

	private static ReplayException unexpected(HttpResponse<String> response) {
		return new ReplayException("%s %s was answered with %d (%s)".formatted(response.request().method(),
				response.uri(), response.statusCode(), problemType(response)));
	}

	private static String problemType(HttpResponse<String> response) {
		try {
			return JSON.readTree(response.body()).path("type").asString("HTTP " + response.statusCode());
		}
		catch (JacksonException ex) {
			return "HTTP " + response.statusCode();
		}
	}

	private static String field(HttpResponse<String> response, String name) {
		try {
			JsonNode value = JSON.readTree(response.body()).path(name);
			if (value.isString()) {
				return value.asString();
			}
		}
		catch (JacksonException ex) {
			// Reported below, like JSON without the field.
		}
		throw new ReplayException("The answer of %s has no %s".formatted(response.uri(), name));
	}

}
