package io.github.rcanbinici.orders.dataimport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;

/** Fails the job before its first step if input files are missing; otherwise starts a new rejects file. */
class ImportStartListener implements JobExecutionListener {

	private final Path inputDir;

	private final RejectsFile rejects;

	ImportStartListener(Path inputDir, RejectsFile rejects) {
		this.inputDir = inputDir;
		this.rejects = rejects;
	}

	@Override
	public void beforeJob(JobExecution jobExecution) {
		List<String> missing = Arrays.stream(StagingFile.values())
			.map(StagingFile::fileName)
			.filter(name -> !Files.isRegularFile(inputDir.resolve(name)))
			.toList();
		if (!missing.isEmpty()) {
			throw new IllegalStateException(
					"Missing import files in %s: %s".formatted(inputDir.toAbsolutePath(), String.join(", ", missing)));
		}
		rejects.reset();
	}

}
