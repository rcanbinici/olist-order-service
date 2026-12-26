package io.github.rcanbinici.replayer;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;

/**
 * Everything that defines a run. It is stored in the journal, so it must never contain the client secret.
 *
 * @param from null for no limit, like to
 * @param speed seconds of history per real second
 * @param maxRate requests per second
 */
record Options(URI apiUrl, URI tokenUrl, Path dataDir, LocalDate from, LocalDate to, int limit, double speed,
		double maxRate, int workers) {
}
