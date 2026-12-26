package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JournalTest {

	private static final String RUN_ID = "run-1";

	private static final Options OPTIONS = new Options(URI.create("http://localhost:1"), URI.create("http://localhost:2"),
			Path.of("data").toAbsolutePath(), LocalDate.parse("2017-05-01"), null, 10, 86_400, 20, 4);

	@TempDir
	private Path stateDir;

	private final FakeTime time = new FakeTime();

	@Test
	void aResumedRunKnowsItsOptionsAndWhatIsDone() {
		writeJournal();

		try (Journal journal = Journal.resume(stateDir, RUN_ID, time)) {
			assertThat(journal.options()).isEqualTo(OPTIONS);
			assertThat(journal.progress()).isEqualTo(Map.of("o1", new Journal.Progress("new1", OrderStatus.APPROVED),
					"o2", new Journal.Progress("new2", OrderStatus.CREATED), "o3", new Journal.Progress(null, null)));
		}
	}

	@Test
	void aLineIsInTheFileBeforeTheCallReturns() throws IOException {
		try (Journal journal = Journal.start(stateDir, RUN_ID, OPTIONS, time)) {
			journal.created("o1", "new1");
			assertThat(Files.readAllLines(file())).hasSize(2).last().asString().contains("\"new1\"");
		}
	}

	@Test
	void aHalfWrittenLastLineIsDropped() throws IOException {
		writeJournal();
		Files.writeString(file(), "{\"type\":\"created\",\"olistOr", StandardOpenOption.APPEND);

		try (Journal journal = Journal.resume(stateDir, RUN_ID, time)) {
			assertThat(journal.progress()).hasSize(3);
			journal.created("o4", "new4");
		}
		try (Journal journal = Journal.resume(stateDir, RUN_ID, time)) {
			assertThat(journal.progress()).hasSize(4).containsKey("o4");
		}
	}

	@Test
	void aRunCanBeResumedFor23HoursAfterItsStart() {
		Journal.start(stateDir, RUN_ID, OPTIONS, time).close();

		time.advance(Duration.ofHours(23));
		try (Journal journal = Journal.resume(stateDir, RUN_ID, time)) {
			// Recent progress must not extend the time: a key from the start of the run can still be needed.
			journal.created("o1", "new1");
		}

		time.advance(Duration.ofSeconds(1));
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> Journal.resume(stateDir, RUN_ID, time))
			.withMessageContaining("23 hours after its start")
			.withMessageContaining("forgets idempotency keys after 24 hours");
	}

	@Test
	void reportsAnUnknownRunAndADamagedJournal() throws IOException {
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> Journal.resume(stateDir, "other", time))
			.withMessageContaining("There is no journal");
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> Journal.resume(stateDir, "../other", time))
			.withMessageContaining("only letters, digits and dashes");

		writeJournal();
		Files.writeString(file(), "not json\n", StandardOpenOption.APPEND);
		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> Journal.resume(stateDir, RUN_ID, time))
			.withMessageContaining("damaged line");
	}

	private void writeJournal() {
		try (Journal journal = Journal.start(stateDir, RUN_ID, OPTIONS, time)) {
			journal.created("o1", "new1");
			journal.skipped("o3", "no items");
			journal.created("o2", "new2");
			journal.statusReached("o1", OrderStatus.APPROVED);
		}
	}

	private Path file() {
		return stateDir.resolve(RUN_ID + ".jsonl");
	}

}
