package io.github.rcanbinici.replayer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Sends the steps of all orders when they are due. An order has at most one step in the queue or in progress: the next
 * one is added only when the previous one has succeeded and is in the journal. So the requests of one order never
 * overtake each other, while different orders run in parallel.
 */
class Replay {

	/** @param orderId the id of the new order, or null if this step creates it */
	private record Action(OrderPlan plan, int stepIndex, String orderId, Instant due) {

		OrderPlan.Step step() {
			return plan.steps().get(stepIndex);
		}

	}

	private final String runId;

	private final OrderApi api;

	private final Journal journal;

	private final Statistics statistics;

	private final Time time;

	private final Executor workers;

	private final Semaphore freeWorkers;

	private final ReentrantLock lock = new ReentrantLock();

	/** Signalled when the queue, the running actions or the failure change. The lock guards all of them. */
	private final Condition changed = lock.newCondition();

	private final PriorityQueue<Action> queue = new PriorityQueue<>(
			Comparator.comparing(Action::due).thenComparing(action -> action.plan().order().id()));

	private final Set<Action> running = new HashSet<>();

	private Throwable failure;

	private Timeline timeline;

	Replay(String runId, OrderApi api, Journal journal, Statistics statistics, Time time, Executor workers,
			int workerCount) {
		this.runId = runId;
		this.api = api;
		this.journal = journal;
		this.statistics = statistics;
		this.time = time;
		this.workers = workers;
		this.freeWorkers = new Semaphore(workerCount);
	}

	/**
	 * Returns when every step is done. A new run starts with the first selected purchase, a resumed one with the
	 * earliest step that is left.
	 * @param plans the selected orders, earliest purchase first
	 */
	void run(List<OrderPlan> plans, double speed) throws InterruptedException {
		List<Action> actions = plans.stream()
			.filter(plan -> !skip(plan))
			.map(this::firstOpenAction)
			.filter(action -> action.stepIndex() < action.plan().steps().size())
			.toList();
		Instant historyStart = journal.progress().isEmpty() ? plans.getFirst().order().purchasedAt()
				: actions.stream().map(action -> action.step().at()).min(Instant::compareTo).orElse(Instant.EPOCH);
		lock.lock();
		try {
			timeline = new Timeline(historyStart, time.now(), speed);
			actions.forEach(action -> enqueue(action.plan(), action.stepIndex(), action.orderId()));
		}
		finally {
			lock.unlock();
		}

		while (true) {
			freeWorkers.acquire();
			Action action = awaitNextDue();
			if (action == null) {
				break;
			}
			workers.execute(() -> perform(action));
		}
		if (failure != null) {
			throw failure instanceof ReplayException ex ? ex : new ReplayException("Unexpected error: " + failure, failure);
		}
	}

	/** How long the oldest unfinished step has been overdue. */
	Duration lag() {
		lock.lock();
		try {
			Instant now = time.now();
			Instant oldest = running.stream().map(Action::due).min(Instant::compareTo).orElse(now);
			if (!queue.isEmpty() && queue.peek().due().isBefore(oldest)) {
				oldest = queue.peek().due();
			}
			return oldest.isBefore(now) ? Duration.between(oldest, now) : Duration.ZERO;
		}
		finally {
			lock.unlock();
		}
	}

	/** The history time up to which everything is done, or null before the start. */
	Instant historyReached() {
		lock.lock();
		try {
			return timeline == null ? null : timeline.historyAt(time.now().minus(lag()));
		}
		finally {
			lock.unlock();
		}
	}

	private boolean skip(OrderPlan plan) {
		String id = plan.order().id();
		Journal.Progress progress = journal.progress().get(id);
		if (progress != null) {
			return progress.skipped();
		}
		if (plan.skipReason() == null) {
			return false;
		}
		skip(id, plan.skipReason());
		return true;
	}

	private void skip(String olistOrderId, String reason) {
		journal.skipped(olistOrderId, reason);
		statistics.orderSkipped(reason);
	}

	private Action firstOpenAction(OrderPlan plan) {
		Journal.Progress progress = journal.progress().get(plan.order().id());
		if (progress == null) {
			return new Action(plan, 0, null, null);
		}
		List<OrderStatus> statuses = plan.steps().stream().map(OrderPlan.Step::status).toList();
		return new Action(plan, statuses.indexOf(progress.reached()) + 1, progress.orderId(), null);
	}

	/** Returns null when nothing is left to do, or after a failure when the running steps have ended. */
	private Action awaitNextDue() throws InterruptedException {
		lock.lock();
		try {
			while (true) {
				if (queue.isEmpty()) {
					if (running.isEmpty()) {
						return null;
					}
					changed.await();
					continue;
				}
				Duration wait = Duration.between(time.now(), queue.peek().due());
				if (!wait.isPositive()) {
					Action action = queue.poll();
					running.add(action);
					statistics.lagged(wait.negated());
					return action;
				}
				time.await(changed, wait);
			}
		}
		finally {
			lock.unlock();
		}
	}

	private void perform(Action action) {
		try {
			String orderId = action.orderId() == null ? create(action) : changeStatus(action);
			ended(action, orderId, null);
		}
		catch (Exception | Error ex) {
			ended(action, null, ex);
		}
		finally {
			freeWorkers.release();
		}
	}

	/** Returns the id of the new order, or null if the service does not accept it. */
	private String create(Action action) throws InterruptedException {
		OlistOrder order = action.plan().order();
		return switch (api.create(idempotencyKey(runId, order.id()), OrderApi.NewOrder.copyOf(order))) {
			case OrderApi.Created created -> {
				journal.created(order.id(), created.orderId());
				statistics.orderCreated(created.repeated());
				yield created.orderId();
			}
			case OrderApi.Rejected rejected -> {
				skip(order.id(), rejected.reason());
				yield null;
			}
		};
	}

	private String changeStatus(Action action) throws InterruptedException {
		api.changeStatus(action.orderId(), action.step().status());
		journal.statusReached(action.plan().order().id(), action.step().status());
		statistics.statusChanged();
		return action.orderId();
	}

	private void ended(Action action, String orderId, Throwable ex) {
		lock.lock();
		try {
			running.remove(action);
			if (ex != null && failure == null) {
				failure = ex;
				queue.clear();
			}
			int next = action.stepIndex() + 1;
			if (failure == null && orderId != null && next < action.plan().steps().size()) {
				enqueue(action.plan(), next, orderId);
			}
			changed.signalAll();
		}
		finally {
			lock.unlock();
		}
	}

	private void enqueue(OrderPlan plan, int stepIndex, String orderId) {
		queue.add(new Action(plan, stepIndex, orderId, timeline.due(plan.steps().get(stepIndex).at())));
	}

	/** The same for every attempt and every resume of a run, and different in every run. */
	static String idempotencyKey(String runId, String olistOrderId) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256")
				.digest((runId + ":" + olistOrderId).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
