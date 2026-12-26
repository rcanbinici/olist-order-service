package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.github.rcanbinici.replayer.StubServer.Answer;
import io.github.rcanbinici.replayer.StubServer.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The whole program against a small imitation of the service that knows idempotency keys and the lifecycle. */
class ReplayerTest {

	private static final String SECRET = "test-secret";

	private static final Pattern STATUS = Pattern.compile("\"status\":\"(\\w+)\"");

	@TempDir
	private Path directory;

	private final FakeTime time = new FakeTime();

	private final ByteArrayOutputStream output = new ByteArrayOutputStream();

	private final Map<String, String> orderIdsByKey = new TreeMap<>();

	private final Map<String, List<String>> statusesByOrderId = new TreeMap<>();

	private int requestsUntilOutage = Integer.MAX_VALUE;

	private StubServer server;

	private Path stateDir;

	@BeforeEach
	void start() throws IOException {
		OlistFiles.writeTo(directory);
		stateDir = directory.resolve("state");
		server = new StubServer();
		server.apiAnswers(this::answer);
	}

	@AfterEach
	void stop() {
		server.close();
	}

	@Test
	void replaysTheSelectedOrders() throws InterruptedException {
		assertThat(newRun()).as(this::output).isZero();

		assertThat(statusesByOrderId.values()).containsExactlyInAnyOrder(
				List.of("created", "approved", "invoiced", "processing", "shipped", "delivered"),
				List.of("created", "approved", "invoiced", "processing", "shipped"),
				List.of("created", "approved", "canceled"));
		assertThat(output()).contains("is finished", "Orders created:  3 (0 of them already existed)",
				"Status changes:  11", "Orders skipped:  1", "1 x no items", "Requests:        14")
			.doesNotContain(SECRET);
	}

	@Test
	void aRunThatWasStoppedCanBeResumedWithoutASecondOrder() throws Exception {
		// The answers of the fifth request and all later ones get lost, although the service still does the work of the fifth.
		requestsUntilOutage = 4;
		assertThat(newRun()).isEqualTo(1);
		assertThat(output()).contains("is not finished", "failed 8 times");
		String runId = runId();
		assertThat(output()).contains("--resume " + runId);

		requestsUntilOutage = Integer.MAX_VALUE;
		assertThat(run("--resume", runId, "--state-dir", stateDir.toString())).as(this::output).isZero();

		assertThat(orderIdsByKey).hasSize(3);
		assertThat(statusesByOrderId.values()).containsExactlyInAnyOrder(
				List.of("created", "approved", "invoiced", "processing", "shipped", "delivered"),
				List.of("created", "approved", "invoiced", "processing", "shipped"),
				List.of("created", "approved", "canceled"));
		String journal = Files.readString(journal());
		assertThat(journal.lines().filter(line -> line.contains("\"type\":\"created\""))).hasSize(3);
		assertThat(journal).doesNotContain(SECRET);

		// Nothing is left to do, so a further resume sends nothing.
		int requests = server.apiRequests.size();
		assertThat(run("--resume", runId, "--state-dir", stateDir.toString())).isZero();
		assertThat(server.apiRequests).hasSize(requests);

		time.advance(Duration.ofHours(24));
		assertThat(run("--resume", runId, "--state-dir", stateDir.toString())).isEqualTo(1);
		assertThat(output()).contains("cannot be resumed");
	}

	@Test
	void theSecretMustBeInTheEnvironment() throws InterruptedException {
		PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8);

		assertThat(new Replayer(Map.of(), time, stream, stream).run()).isEqualTo(2);
		assertThat(output()).contains("REPLAYER_CLIENT_SECRET is not set");
	}

	@Test
	void helpAndWrongUsageNeedNoSecret() throws InterruptedException {
		PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8);
		Replayer replayer = new Replayer(Map.of(), time, stream, stream);

		assertThat(replayer.run("--help")).isZero();
		assertThat(output()).isEqualTo(CommandLine.HELP);
		assertThat(replayer.run("--limit", "x")).isEqualTo(2);
		assertThat(output()).contains("--limit has an invalid value: x");
	}

	private int newRun() throws InterruptedException {
		return run("--data-dir", directory.toString(), "--state-dir", stateDir.toString(), "--api-url",
				server.url().toString(), "--token-url", server.tokenUrl().toString(), "--workers", "1");
	}

	private int run(String... args) throws InterruptedException {
		PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8);
		return new Replayer(Map.of("REPLAYER_CLIENT_SECRET", SECRET), time, stream, stream).run(args);
	}

	private String output() {
		return output.toString(StandardCharsets.UTF_8);
	}

	private String runId() throws IOException {
		return journal().getFileName().toString().replace(".jsonl", "");
	}

	private Path journal() throws IOException {
		try (Stream<Path> files = Files.list(stateDir)) {
			return files.toList().getFirst();
		}
	}

	private synchronized Answer answer(Request request) {
		int number = server.apiRequests.size();
		if (number - 1 > requestsUntilOutage) {
			return Answer.LOST;
		}
		Answer answer = process(request);
		return number > requestsUntilOutage ? Answer.LOST : answer;
	}

	private Answer process(Request request) {
		if (request.path().equals("/api/orders")) {
			boolean repeated = orderIdsByKey.containsKey(request.idempotencyKey());
			String id = orderIdsByKey.computeIfAbsent(request.idempotencyKey(), _ -> "new" + orderIdsByKey.size());
			List<String> statuses = statusesByOrderId.computeIfAbsent(id, _ -> new ArrayList<>(List.of("created")));
			return new Answer(201, json(id, statuses), repeated);
		}
		String id = request.path().split("/")[3];
		List<String> statuses = statusesByOrderId.get(id);
		if (request.method().equals("POST")) {
			Matcher status = STATUS.matcher(request.body());
			assertThat(status.find()).isTrue();
			if (!OrderStatus.fromValue(statuses.getLast()).canChangeTo(OrderStatus.fromValue(status.group(1)))) {
				return Answer.problem(409, "illegal-status-transition");
			}
			statuses.add(status.group(1));
		}
		return Answer.of(200, json(id, statuses));
	}

	private static String json(String id, List<String> statuses) {
		return "{\"id\": \"%s\", \"status\": \"%s\"}".formatted(id, statuses.getLast());
	}

}
