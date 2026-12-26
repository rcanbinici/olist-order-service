package io.github.rcanbinici.replayer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Takes the place of the order service and of Keycloak. */
class StubServer implements AutoCloseable {

	record Request(String method, String path, String authorization, String idempotencyKey, String body) {
	}

	/** @param status 0 to close the connection without an answer */
	record Answer(int status, String body, boolean repeated) {

		static final Answer LOST = new Answer(0, "", false);

		static Answer of(int status, String body) {
			return new Answer(status, body, false);
		}

		static Answer problem(int status, String name) {
			return of(status, "{\"type\": \"urn:olist-order-service:problem:%s\", \"status\": %d}".formatted(name, status));
		}

	}

	final List<Request> tokenRequests = new CopyOnWriteArrayList<>();

	final List<Request> apiRequests = new CopyOnWriteArrayList<>();

	private final HttpServer server;

	private final ExecutorService threads = Executors.newCachedThreadPool();

	/** Issues the tokens token-1, token-2 and so on, unless it is replaced. */
	private volatile Function<Request, Answer> keycloak = _ -> Answer.of(200,
			"{\"access_token\": \"token-%d\", \"expires_in\": 300}".formatted(tokenRequests.size()));

	private volatile Function<Request, Answer> api = _ -> Answer.problem(500, "internal-error");

	StubServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(threads);
		server.createContext("/token", exchange -> answer(exchange, tokenRequests, keycloak));
		server.createContext("/api/orders", exchange -> answer(exchange, apiRequests, api));
		server.start();
	}

	URI url() {
		return URI.create("http://localhost:" + server.getAddress().getPort());
	}

	URI tokenUrl() {
		return url().resolve("/token");
	}

	void keycloakAnswers(Function<Request, Answer> answers) {
		keycloak = answers;
	}

	void apiAnswers(Function<Request, Answer> answers) {
		api = answers;
	}

	/** Gives the answers one after the other. */
	void apiAnswers(Answer... answers) {
		apiAnswers(_ -> answers[apiRequests.size() - 1]);
	}

	@Override
	public void close() {
		server.stop(0);
		threads.shutdownNow();
	}

	private static void answer(HttpExchange exchange, List<Request> requests, Function<Request, Answer> answers)
			throws IOException {
		try (exchange) {
			Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
					exchange.getRequestHeaders().getFirst("Authorization"),
					exchange.getRequestHeaders().getFirst("Idempotency-Key"),
					new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			requests.add(request);
			Answer answer = answers.apply(request);
			if (answer.status() == 0) {
				return;
			}
			if (answer.repeated()) {
				exchange.getResponseHeaders().add("Idempotent-Replayed", "true");
			}
			byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(answer.status(), body.length);
			exchange.getResponseBody().write(body);
		}
	}

}
