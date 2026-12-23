package io.github.rcanbinici.orders.dataimport;

import org.springframework.batch.core.listener.SkipListener;
import org.springframework.batch.infrastructure.item.file.FlatFileParseException;

/** Records every skipped row of one file. Write errors are never skipped, so they need no handling here. */
class RejectedRowListener implements SkipListener<StagingRow, StagingRow> {

	private final StagingFile file;

	private final RejectsFile rejects;

	RejectedRowListener(StagingFile file, RejectsFile rejects) {
		this.file = file;
		this.rejects = rejects;
	}

	/** The line could not be split into the expected columns. */
	@Override
	public void onSkipInRead(Throwable t) {
		if (t instanceof FlatFileParseException ex) {
			Throwable reason = ex.getCause() != null ? ex.getCause() : ex;
			rejects.append(file.fileName(), ex.getLineNumber(), String.valueOf(reason.getMessage()));
		}
	}

	/** The row has the right columns but an invalid value. */
	@Override
	public void onSkipInProcess(StagingRow row, Throwable t) {
		rejects.append(file.fileName(), row.lineNumber(), String.valueOf(t.getMessage()));
	}

}
