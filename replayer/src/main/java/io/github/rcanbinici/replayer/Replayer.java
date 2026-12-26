package io.github.rcanbinici.replayer;

import java.io.PrintStream;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** The command line program. */
class Replayer {

	/** Not an option, because arguments show up in process lists and in the shell history. */
	static final String SECRET_VARIABLE = "REPLAYER_CLIENT_SECRET";

	private static final DateTimeFormatter RUN_ID_TIME = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss")
		.withZone(ZoneOffset.UTC);

	private static final DateTimeFormatter HISTORY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
		.withZone(OlistData.ZONE);

	private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final Map<String, String> environment;

	private final Time time;

	private final PrintStream out;

	private final PrintStream err;

	Replayer(Map<String, String> environment, Time time, PrintStream out, PrintStream err) {
		this.environment = environment;
		this.time = time;
		this.out = out;
		this.err = err;
	}

	public static void main(String[] args) throws InterruptedException {
		System.exit(new Replayer(System.getenv(), Time.system(), System.out, System.err).run(args));
	}

	/** Returns the exit code: 0 for success, 1 for a replay that stopped, 2 for wrong usage. */
	int run(String... args) throws InterruptedException {
		CommandLine command;
		try {
			command = CommandLine.parse(args);
		}
		catch (CommandLine.UsageException ex) {
			err.println(ex.getMessage() + ". --help lists the options.");
			return 2;
		}
		if (command.help()) {
			out.print(CommandLine.HELP);
			return 0;
		}
		String secret = environment.get(SECRET_VARIABLE);
		if (secret == null || secret.isBlank()) {
			err.println("The environment variable " + SECRET_VARIABLE + " is not set.");
			return 2;
		}

		boolean resumed = command.resumeRunId() != null;
		String runId = resumed ? command.resumeRunId() : newRunId();
		try {
			// A new run gets its journal only when its data could be read, so a wrong --data-dir leaves nothing behind.
			List<OrderPlan> plans = resumed ? null : plan(command.options());
			try (Journal journal = resumed ? Journal.resume(command.stateDir(), runId, time)
					: Journal.start(command.stateDir(), runId, command.options(), time)) {
				out.println((resumed ? "Resuming run " : "Starting run ") + runId);
				replay(runId, journal, resumed ? plan(journal.options()) : plans, secret);
			}
			return 0;
		}
		catch (ReplayException ex) {
			err.println("The replay stopped: " + ex.getMessage());
			if (ex.getCause() != null) {
				err.println("Cause: " + ex.getCause());
			}
			return 1;
		}
	}

	private void replay(String runId, Journal journal, List<OrderPlan> plans, String secret)
			throws InterruptedException {
		Options options = journal.options();
		Statistics statistics = new Statistics();
		Instant start = time.now();
		// HTTP/1.1, because the upgrade to HTTP/2 that the client tries by default brings nothing here.
		try (HttpClient client = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(5))
			.build();
				ExecutorService workers = Executors.newFixedThreadPool(options.workers());
				ScheduledExecutorService progress = Executors.newSingleThreadScheduledExecutor()) {
			AccessTokens tokens = new AccessTokens(options.tokenUrl(), secret,
					new RetryingHttp(client, RateLimit.none(time), time), time);
			RetryingHttp apiHttp = new RetryingHttp(client, new RateLimit(options.maxRate(), time), time);
			Replay replay = new Replay(runId, new HttpOrderApi(options.apiUrl(), tokens, apiHttp, time), journal,
					statistics, time, workers, options.workers());
			progress.scheduleAtFixedRate(() -> printProgress(replay, statistics), 10, 10, TimeUnit.SECONDS);
			boolean finished = false;
			try {
				replay.run(plans, options.speed());
				finished = true;
			}
			finally {
				progress.shutdownNow();
				out.println("Run " + runId + (finished ? " is finished:" : " is not finished. Until now:"));
				out.println(statistics.summary(Duration.between(start, time.now()), apiHttp.requests()));
				if (!finished) {
					out.println("Continue with --resume " + runId);
				}
			}
		}
	}

	private static List<OrderPlan> plan(Options options) {
		List<OrderPlan> plans = new OlistData(options.dataDir()).read(options.from(), options.to(), options.limit())
			.stream()
			.map(OrderPlan::of)
			.toList();
		if (plans.isEmpty()) {
			throw new ReplayException("The data has no orders between --from and --to");
		}
		return plans;
	}

	private void printProgress(Replay replay, Statistics statistics) {
		Instant reached = replay.historyReached();
		if (reached != null) {
			out.printf("%s  history %s, %s, lag %s s%n", LocalDateTime.now().format(CLOCK_TIME),
					HISTORY_TIME.format(reached), statistics.line(), Statistics.seconds(replay.lag()));
		}
	}

	private String newRunId() {
		return RUN_ID_TIME.format(time.now()) + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

}
