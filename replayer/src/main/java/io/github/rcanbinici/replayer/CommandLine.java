package io.github.rcanbinici.replayer;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The parsed arguments: help, or the run to resume, or the options of a new run.
 *
 * @param resumeRunId null for a new run
 * @param options null for a resumed run, which takes them from its journal
 */
record CommandLine(boolean help, Path stateDir, String resumeRunId, Options options) {

	static final String HELP = """
			Replays historical Olist orders as new orders through the API of the order service.

			Usage: java -jar replayer/target/olist-replayer.jar [options]

			  --from <date>        first purchase day, such as 2017-05-01 (default: no limit)
			  --to <date>          day after the last purchase day (default: no limit)
			  --limit <n>          number of orders, earliest purchases first (default: 500)
			  --speed <n>          seconds of history per real second (default: 86400, one day per second)
			  --max-rate <n>       most requests per second (default: 20)
			  --workers <n>        orders that are processed at the same time (default: 4)
			  --data-dir <path>    directory with the Olist CSV files (default: data/olist)
			  --api-url <url>      the order service (default: http://localhost:8080)
			  --token-url <url>    the token endpoint of Keycloak
			                       (default: http://localhost:8180/realms/olist/protocol/openid-connect/token)
			  --state-dir <path>   directory for the journals of the runs (default: replayer-state)
			  --resume <run id>    continue an interrupted run with its own options; only --state-dir may be added
			  --help               show this text

			The client secret comes from the environment variable REPLAYER_CLIENT_SECRET.
			A run can be resumed until 23 hours after its start, because the service forgets
			idempotency keys after 24 hours.
			""";

	private static final Set<String> NAMES = Set.of("--from", "--to", "--limit", "--speed", "--max-rate", "--workers",
			"--data-dir", "--api-url", "--token-url", "--state-dir", "--resume");

	static class UsageException extends RuntimeException {

		UsageException(String message) {
			super(message);
		}

	}

	static CommandLine parse(String... args) {
		Map<String, String> values = new HashMap<>();
		for (int i = 0; i < args.length; i += 2) {
			if (args[i].equals("--help")) {
				return new CommandLine(true, null, null, null);
			}
			if (!NAMES.contains(args[i])) {
				// Does not repeat the argument, because someone may have tried to pass the secret this way.
				throw new UsageException("Argument %d is not an option".formatted(i + 1));
			}
			if (i + 1 == args.length) {
				throw new UsageException(args[i] + " needs a value");
			}
			if (values.put(args[i], args[i + 1]) != null) {
				throw new UsageException(args[i] + " is given twice");
			}
		}

		Path stateDir = Path.of(values.getOrDefault("--state-dir", "replayer-state"));
		String runId = values.get("--resume");
		if (runId == null) {
			return new CommandLine(false, stateDir, null, options(values));
		}
		values.remove("--resume");
		values.remove("--state-dir");
		if (!values.isEmpty()) {
			throw new UsageException("--resume takes the options from the journal of the run, so "
					+ String.join(", ", values.keySet()) + " cannot be given");
		}
		return new CommandLine(false, stateDir, runId, null);
	}

	private static Options options(Map<String, String> values) {
		LocalDate from = read(values, "--from", null, LocalDate::parse);
		LocalDate to = read(values, "--to", null, LocalDate::parse);
		if (from != null && to != null && !from.isBefore(to)) {
			throw new UsageException("--from must be before --to");
		}
		return new Options(read(values, "--api-url", "http://localhost:8080", CommandLine::httpUrl),
				read(values, "--token-url", "http://localhost:8180/realms/olist/protocol/openid-connect/token",
						CommandLine::httpUrl),
				// Absolute, so that the run can be resumed from another directory.
				read(values, "--data-dir", "data/olist", Path::of).toAbsolutePath().normalize(), from, to,
				read(values, "--limit", "500", CommandLine::positiveInt),
				read(values, "--speed", "86400", CommandLine::positiveDouble),
				read(values, "--max-rate", "20", CommandLine::positiveDouble),
				read(values, "--workers", "4", CommandLine::positiveInt));
	}

	private static <T> T read(Map<String, String> values, String name, String defaultValue,
			Function<String, T> parser) {
		String value = values.getOrDefault(name, defaultValue);
		if (value == null) {
			return null;
		}
		try {
			return parser.apply(value);
		}
		catch (RuntimeException ex) {
			throw new UsageException("%s has an invalid value: %s".formatted(name, value));
		}
	}

	private static int positiveInt(String value) {
		int number = Integer.parseInt(value);
		if (number < 1) {
			throw new IllegalArgumentException();
		}
		return number;
	}

	private static double positiveDouble(String value) {
		double number = Double.parseDouble(value);
		if (!(number > 0) || Double.isInfinite(number)) {
			throw new IllegalArgumentException();
		}
		return number;
	}

	private static URI httpUrl(String value) {
		URI url = URI.create(value);
		if (url.getHost() == null || !Set.of("http", "https").contains(url.getScheme())) {
			throw new IllegalArgumentException();
		}
		return url;
	}

}
