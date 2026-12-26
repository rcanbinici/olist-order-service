package io.github.rcanbinici.replayer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The memory of a run: a JSON Lines file that starts with the options and then gets one line for every finished step.
 * If the process dies between a request and its line, the resumed run sends that request again, which is safe.
 */
class Journal implements AutoCloseable {

	/**
	 * One hour less than the service remembers idempotency keys; a create with a forgotten key makes a second order.
	 * Measured from the start of the run, because every key of the run is newer than that. The last line says nothing
	 * about the age of a key whose answer got lost.
	 */
	static final Duration MAX_AGE = Duration.ofHours(23);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
	@JsonSubTypes({ @JsonSubTypes.Type(value = RunStarted.class, name = "run"),
			@JsonSubTypes.Type(value = OrderCreated.class, name = "created"),
			@JsonSubTypes.Type(value = StatusReached.class, name = "status"),
			@JsonSubTypes.Type(value = OrderSkipped.class, name = "skipped") })
	private sealed interface Entry {

		Instant at();

	}

	private record RunStarted(Instant at, String runId, Options options) implements Entry {
	}

	private record OrderCreated(Instant at, String olistOrderId, String orderId) implements Entry {
	}

	private record StatusReached(Instant at, String olistOrderId, OrderStatus status) implements Entry {
	}

	private record OrderSkipped(Instant at, String olistOrderId, String reason) implements Entry {
	}

	/**
	 * How far an earlier part of the run got with one order.
	 *
	 * @param orderId the id of the new order, or null if the order was skipped
	 * @param reached the last status, or null if the order was skipped
	 */
	record Progress(String orderId, OrderStatus reached) {

		boolean skipped() {
			return orderId == null;
		}

	}

	private final Options options;

	private final Map<String, Progress> progress;

	private final Time time;

	private final OutputStream output;

	private Journal(Path file, Options options, Map<String, Progress> progress, Time time) throws IOException {
		this.options = options;
		this.progress = progress;
		this.time = time;
		this.output = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	static Journal start(Path stateDir, String runId, Options options, Time time) {
		Path file = file(stateDir, runId);
		try {
			Files.createDirectories(stateDir);
			Files.createFile(file);
			Journal journal = new Journal(file, options, Map.of(), time);
			journal.append(new RunStarted(time.now(), runId, options));
			return journal;
		}
		catch (IOException ex) {
			throw new ReplayException("Cannot create the journal " + file, ex);
		}
	}

	static Journal resume(Path stateDir, String runId, Time time) {
		Path file = file(stateDir, runId);
		if (!Files.isRegularFile(file)) {
			throw new ReplayException("There is no journal %s; see the option --state-dir".formatted(file));
		}
		try {
			dropUnfinishedLine(file);
			List<Entry> entries = read(file);
			if (entries.isEmpty() || !(entries.getFirst() instanceof RunStarted run)) {
				throw new ReplayException("%s does not start with the options of a run".formatted(file));
			}
			Duration age = Duration.between(run.at(), time.now());
			if (age.compareTo(MAX_AGE) > 0) {
				throw new ReplayException(("Run %s started %d hours ago and cannot be resumed more than %d hours after "
						+ "its start: the service forgets idempotency keys after 24 hours, so orders could be "
						+ "created twice. Start a new run instead.")
					.formatted(runId, age.toHours(), MAX_AGE.toHours()));
			}
			return new Journal(file, run.options(), progress(entries), time);
		}
		catch (IOException ex) {
			throw new ReplayException("Cannot read the journal " + file, ex);
		}
	}

	Options options() {
		return options;
	}

	/** What earlier parts of the run finished, by Olist order id; empty for a new run. */
	Map<String, Progress> progress() {
		return progress;
	}

	void created(String olistOrderId, String orderId) {
		append(new OrderCreated(time.now(), olistOrderId, orderId));
	}

	void statusReached(String olistOrderId, OrderStatus status) {
		append(new StatusReached(time.now(), olistOrderId, status));
	}

	void skipped(String olistOrderId, String reason) {
		append(new OrderSkipped(time.now(), olistOrderId, reason));
	}

	@Override
	public void close() {
		try {
			output.close();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** The stream has no buffer, so the line survives the death of the process as soon as this returns. */
	private synchronized void append(Entry entry) {
		try {
			output.write((JSON.writerFor(Entry.class).writeValueAsString(entry) + "\n").getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new ReplayException("Cannot write to the journal", ex);
		}
	}

	private static Path file(Path stateDir, String runId) {
		if (!runId.matches("[0-9A-Za-z-]+")) {
			throw new ReplayException("A run id has only letters, digits and dashes");
		}
		return stateDir.resolve(runId + ".jsonl");
	}

	/** A process that died while writing can leave half a line, to which the next one must not be added. */
	private static void dropUnfinishedLine(Path file) throws IOException {
		byte[] content = Files.readAllBytes(file);
		int end = content.length;
		while (end > 0 && content[end - 1] != '\n') {
			end--;
		}
		if (end < content.length) {
			Files.write(file, Arrays.copyOf(content, end));
		}
	}

	private static List<Entry> read(Path file) throws IOException {
		try {
			return Files.readAllLines(file).stream().map(line -> JSON.readValue(line, Entry.class)).toList();
		}
		catch (JacksonException ex) {
			throw new ReplayException("The journal %s has a damaged line".formatted(file), ex);
		}
	}

	private static Map<String, Progress> progress(List<Entry> entries) {
		Map<String, Progress> progress = new HashMap<>();
		for (Entry entry : entries) {
			switch (entry) {
				case RunStarted _ -> {
				}
				case OrderCreated created ->
					progress.put(created.olistOrderId(), new Progress(created.orderId(), OrderStatus.CREATED));
				case StatusReached reached -> progress.computeIfPresent(reached.olistOrderId(),
						(_, order) -> new Progress(order.orderId(), reached.status()));
				case OrderSkipped skipped -> progress.put(skipped.olistOrderId(), new Progress(null, null));
			}
		}
		return progress;
	}

}
