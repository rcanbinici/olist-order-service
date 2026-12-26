package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** With a fake clock and, unless a test is about parallel work, with the requests sent by the calling thread. */
class ReplayTest {

	private static final double ONE_HOUR_PER_SECOND = 3_600;

	private static final Executor SAME_THREAD = Runnable::run;

	@TempDir
	private Path stateDir;

	private final FakeTime time = new FakeTime();

	private final Statistics statistics = new Statistics();

	private final FakeApi api = new FakeApi();

	@Test
	void everyStepIsSentWhenItIsDue() throws InterruptedException {
		replay("run", TestOrders.order("a", OrderStatus.DELIVERED, 0, 1, 10, 30),
				TestOrders.order("b", OrderStatus.APPROVED, 5, 20, null, null));

		assertThat(api.calls).containsExactly("0 a created", "1 a approved", "5 b created", "10 a invoiced",
				"10 a processing", "10 a shipped", "20 b approved", "30 a delivered");
		assertThat(statistics.maxLag()).isZero();
	}

	@Test
	void aReplayHeldBackByTheMaxRateCatchesUp() throws InterruptedException {
		api.rateLimit = new RateLimit(0.5, time);

		replay("run", TestOrders.order("a", OrderStatus.SHIPPED, 0, 1, 2, null),
				TestOrders.order("b", OrderStatus.APPROVED, 1, 60, null, null));

		// One request every two seconds until the last one, which is on time again.
		assertThat(api.calls).containsExactly("0 a created", "2 a approved", "4 b created", "6 a invoiced",
				"8 a processing", "10 a shipped", "60 b approved");
		assertThat(statistics.maxLag()).isEqualTo(Duration.ofSeconds(6));
	}

	@Test
	void theLagIsTheDelayOfTheOldestUnfinishedStep() throws InterruptedException {
		List<Duration> lags = new ArrayList<>();
		List<Instant> reached = new ArrayList<>();
		Replay[] replay = new Replay[1];
		api.beforeAnswer = () -> {
			time.advance(Duration.ofSeconds(3));
			lags.add(replay[0].lag());
			reached.add(replay[0].historyReached());
		};
		try (Journal journal = Journal.start(stateDir, "run", options(), time)) {
			replay[0] = new Replay("run", api, journal, statistics, time, SAME_THREAD, 1);
			replay[0].run(plans(TestOrders.order("a", OrderStatus.APPROVED, 0, 1, null, null)), ONE_HOUR_PER_SECOND);
		}

		assertThat(lags).containsExactly(Duration.ofSeconds(3), Duration.ofSeconds(5));
		assertThat(reached).containsExactly(TestOrders.PURCHASED_AT,
				TestOrders.PURCHASED_AT.plus(Duration.ofHours(1)));
	}

	@Test
	void parallelWorkersKeepTheOrderOfEveryOrder() throws InterruptedException {
		int orders = 50;
		AtomicInteger inProgress = new AtomicInteger();
		AtomicInteger mostInProgress = new AtomicInteger();
		api.beforeAnswer = () -> {
			mostInProgress.accumulateAndGet(inProgress.incrementAndGet(), Math::max);
			Thread.sleep(1);
			inProgress.decrementAndGet();
		};
		OlistOrder[] history = new OlistOrder[orders];
		for (int i = 0; i < orders; i++) {
			history[i] = TestOrders.order("order" + i, OrderStatus.DELIVERED, 0, 0, 0, 0);
		}

		try (ExecutorService workers = Executors.newFixedThreadPool(4)) {
			replay("run", workers, 4, history);
		}

		assertThat(mostInProgress).hasValueBetween(2, 4);
		for (OlistOrder order : history) {
			assertThat(api.calls.stream().map(call -> call.split(" ", 2)[1]).filter(call -> call.startsWith(order.id() + " ")))
				.containsExactly(order.id() + " created", order.id() + " approved", order.id() + " invoiced",
						order.id() + " processing", order.id() + " shipped", order.id() + " delivered");
		}
	}

	@Test
	void aStepIsInTheJournalBeforeTheNextRequestOfTheOrder() throws InterruptedException {
		List<Integer> linesBeforeRequest = new ArrayList<>();
		api.beforeAnswer = () -> linesBeforeRequest.add(Files.readAllLines(stateDir.resolve("run.jsonl")).size());

		replay("run", TestOrders.order("a", OrderStatus.DELIVERED, 0, 1, 2, 3));

		assertThat(linesBeforeRequest).containsExactly(1, 2, 3, 4, 5, 6);
	}

	@Test
	void skippedOrdersAreCountedWithTheirReason() throws InterruptedException {
		OlistOrder withoutItems = TestOrders.withContent(List.of(), List.of(TestOrders.payment("boleto")));
		api.rejected.add("b");

		replay("run", withoutItems, TestOrders.order("b", OrderStatus.APPROVED, 0, 1, null, null));

		assertThat(api.calls).containsExactly("0 b created");
		assertThat(statistics.summary(Duration.ofSeconds(2), 1)).contains("Orders created:  0", "Orders skipped:  2",
				"1 x no items", "1 x total mismatch");
	}

	@Test
	void aResumedRunContinuesWithTheStepsThatAreLeft() throws InterruptedException {
		OlistOrder[] history = { TestOrders.order("a", OrderStatus.DELIVERED, 0, 1, 2, 50),
				TestOrders.order("b", OrderStatus.APPROVED, 3, 4, null, null),
				TestOrders.order("c", OrderStatus.APPROVED, 20, 24, null, null) };
		api.rejected.add("b");
		api.failAt = "c created";
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> replay("run", history))
			.withMessage("service is down");
		assertThat(api.calls).containsExactly("0 a created", "1 a approved", "2 a invoiced", "2 a processing",
				"2 a shipped", "3 b created", "20 c created");
		String keyOfC = api.keys.get("c");

		api.calls.clear();
		api.failAt = null;
		time.advance(Duration.ofHours(1));
		Instant resumedAt = time.now();
		try (Journal journal = Journal.resume(stateDir, "run", time)) {
			new Replay("run", api, journal, statistics, time, SAME_THREAD, 1).run(plans(history), ONE_HOUR_PER_SECOND);
		}

		// The first open step is due at once, and the gaps after it are the historical ones.
		long start = Duration.between(FakeTime.START, resumedAt).toSeconds();
		assertThat(api.calls).containsExactly(start + " c created", (start + 4) + " c approved",
				(start + 30) + " a delivered");
		assertThat(api.keys.get("c")).isEqualTo(keyOfC);
	}

	@Test
	void theKeyIsTheHashOfTheRunAndTheOrder() {
		// printf 'run-1:order-1' | sha256sum
		assertThat(Replay.idempotencyKey("run-1", "order-1")).isEqualTo(EXPECTED_KEY);
		assertThat(Replay.idempotencyKey("run-2", "order-1")).isNotEqualTo(EXPECTED_KEY);
	}

	private static final String EXPECTED_KEY = "4a25e5f42f68f13bb67ca7d43d67143ced3d116504007261718f85d6f9b45bad";

	private void replay(String runId, OlistOrder... orders) throws InterruptedException {
		replay(runId, SAME_THREAD, 1, orders);
	}

	private void replay(String runId, Executor workers, int workerCount, OlistOrder... orders)
			throws InterruptedException {
		try (Journal journal = Journal.start(stateDir, runId, options(), time)) {
			new Replay(runId, api, journal, statistics, time, workers, workerCount).run(plans(orders),
					ONE_HOUR_PER_SECOND);
		}
	}

	private static List<OrderPlan> plans(OlistOrder... orders) {
		return List.of(orders).stream().map(OrderPlan::of).toList();
	}

	private static Options options() {
		return new Options(URI.create("http://localhost"), URI.create("http://localhost"), Path.of("data"), null, null, 1,
				1, 1, 1);
	}

	private interface Hook {

		void run() throws IOException, InterruptedException;

	}

	/** Writes down each call with the seconds since the start. */
	private class FakeApi implements OrderApi {

		private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

		private final Map<String, String> keys = new ConcurrentHashMap<>();

		private final Set<String> rejected = new HashSet<>();

		private RateLimit rateLimit = RateLimit.none(time);

		private Hook beforeAnswer = () -> {
		};

		private String failAt;

		@Override
		public Creation create(String idempotencyKey, NewOrder order) throws InterruptedException {
			String id = order.customerId().replace("customer-of-", "");
			keys.put(id, idempotencyKey);
			record(id + " created");
			return rejected.contains(id) ? new Rejected("total mismatch") : new Created("new-" + id, false);
		}

		@Override
		public void changeStatus(String orderId, OrderStatus status) throws InterruptedException {
			record(orderId.replace("new-", "") + " " + status.getValue());
		}

		private void record(String call) throws InterruptedException {
			rateLimit.acquire();
			calls.add(time.elapsed().toSeconds() + " " + call);
			try {
				beforeAnswer.run();
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
			if (call.equals(failAt)) {
				throw new ReplayException("service is down");
			}
		}

	}

}
