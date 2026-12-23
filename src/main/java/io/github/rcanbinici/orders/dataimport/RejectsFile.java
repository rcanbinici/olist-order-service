package io.github.rcanbinici.orders.dataimport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** The CSV file that lists the rows skipped in the latest run. */
class RejectsFile {

	static final String FILE_NAME = "import-rejects.csv";

	private final Path path;

	RejectsFile(Path outputDir) {
		this.path = outputDir.resolve(FILE_NAME);
	}

	/** Starts an empty file, replacing the one from the previous run. */
	void reset() {
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, "file,line_number,reason\n");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	void append(String fileName, int lineNumber, String reason) {
		String line = "%s,%d,\"%s\"\n".formatted(fileName, lineNumber, reason.replace("\"", "\"\""));
		try {
			Files.writeString(path, line, StandardOpenOption.APPEND);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
