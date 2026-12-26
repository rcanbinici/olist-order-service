package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CommandLineTest {

	@Test
	void theDefaultsAreTheOnesInTheHelp() {
		CommandLine command = CommandLine.parse();

		assertThat(command.options()).isEqualTo(new Options(URI.create("http://localhost:8080"),
				URI.create("http://localhost:8180/realms/olist/protocol/openid-connect/token"),
				Path.of("data/olist").toAbsolutePath(), null, null, 500, 86_400, 20, 4));
		assertThat(command.stateDir()).isEqualTo(Path.of("replayer-state"));
		assertThat(command.resumeRunId()).isNull();
		assertThat(CommandLine.HELP).contains("(default: http://localhost:8080)",
				"(default: http://localhost:8180/realms/olist/protocol/openid-connect/token)", "(default: data/olist)",
				"(default: 500)", "(default: 86400,", "(default: 20)", "(default: 4)", "(default: replayer-state)");
	}

	@Test
	void readsTheOptions() {
		Options options = CommandLine
			.parse("--from", "2017-05-01", "--to", "2017-06-01", "--limit", "20", "--speed", "0.5", "--max-rate", "2.5",
					"--workers", "1")
			.options();

		assertThat(options.from()).isEqualTo(LocalDate.parse("2017-05-01"));
		assertThat(options.to()).isEqualTo(LocalDate.parse("2017-06-01"));
		assertThat(options.limit()).isEqualTo(20);
		assertThat(options.speed()).isEqualTo(0.5);
		assertThat(options.maxRate()).isEqualTo(2.5);
		assertThat(options.workers()).isEqualTo(1);
	}

	@Test
	void aResumedRunTakesItsOptionsFromTheJournal() {
		CommandLine command = CommandLine.parse("--resume", "run-1", "--state-dir", "elsewhere");

		assertThat(command.resumeRunId()).isEqualTo("run-1");
		assertThat(command.stateDir()).isEqualTo(Path.of("elsewhere"));
		assertThat(command.options()).isNull();
		assertUsageError("--limit", "--resume", "run-1", "--limit", "5");
	}

	@ParameterizedTest
	@ValueSource(strings = { "--limit 0", "--limit many", "--speed 0", "--speed -1", "--speed NaN",
			"--max-rate Infinity", "--workers 0", "--from 01.05.2017", "--api-url localhost:8080", "--limit",
			"--limit 1 --limit 2", "--from 2017-05-02 --to 2017-05-02" })
	void rejectsInvalidArguments(String arguments) {
		assertUsageError("--", arguments.split(" "));
	}

	@Test
	void doesNotRepeatAnUnknownArgument() {
		assertThatExceptionOfType(CommandLine.UsageException.class)
			.isThrownBy(() -> CommandLine.parse("--client-secret=hunter2"))
			.withMessage("Argument 1 is not an option");
	}

	private static void assertUsageError(String message, String... arguments) {
		assertThatExceptionOfType(CommandLine.UsageException.class).isThrownBy(() -> CommandLine.parse(arguments))
			.withMessageContaining(message);
	}

}
