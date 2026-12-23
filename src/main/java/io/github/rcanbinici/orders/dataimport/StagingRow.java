package io.github.rcanbinici.orders.dataimport;

import java.util.List;

/** One CSV row as read, with its line number in the file and its values in column order. */
record StagingRow(int lineNumber, List<String> values) {
}
