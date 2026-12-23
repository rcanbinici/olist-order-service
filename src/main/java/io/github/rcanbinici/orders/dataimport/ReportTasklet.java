package io.github.rcanbinici.orders.dataimport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/** Logs the result of the import and writes it to a Markdown file. */
class ReportTasklet implements Tasklet {

	static final String FILE_NAME = "import-report.md";

	private static final Logger log = LoggerFactory.getLogger(ReportTasklet.class);

	private static final List<String> DOMAIN_TABLES = List.of("category", "product", "seller", "customer", "orders",
			"order_line", "payment");

	// Orders that did not come from the dataset have no source_customer_id and are not counted.
	private static final Map<String, String> DATA_QUALITY = ordered(
			"Orders handed to the carrier before purchase", """
					SELECT count(*) FROM orders
					WHERE source_customer_id IS NOT NULL AND delivered_to_carrier_at < purchased_at""",
			"Orders delivered before they were handed to the carrier", """
					SELECT count(*) FROM orders
					WHERE source_customer_id IS NOT NULL AND delivered_to_customer_at < delivered_to_carrier_at""",
			"Orders with status delivered but no delivery date", """
					SELECT count(*) FROM orders
					WHERE source_customer_id IS NOT NULL AND status = 'delivered'
					AND delivered_to_customer_at IS NULL""");

	private static final Map<String, String> LEFT_OUT = ordered(
			"Customer rows without an imported order", """
					SELECT count(*) FROM staging.customers c
					WHERE NOT EXISTS (SELECT FROM orders o WHERE o.source_customer_id = c.customer_id)""",
			"Orders without a customer row", """
					SELECT count(*) FROM staging.orders s
					WHERE NOT EXISTS (SELECT FROM orders o WHERE o.id = s.order_id)""",
			"Order items without an imported order, product or seller", """
					SELECT count(*) FROM staging.order_items i
					WHERE NOT EXISTS (SELECT FROM order_line l
						WHERE l.order_id = i.order_id AND l.line_number = i.order_item_id::integer)""",
			"Payments without an imported order", """
					SELECT count(*) FROM staging.payments s
					WHERE NOT EXISTS (SELECT FROM payment p
						WHERE p.order_id = s.order_id AND p.sequence = s.payment_sequential::integer)""");

	private final JdbcTemplate jdbc;

	private final Path outputDir;

	ReportTasklet(JdbcTemplate jdbc, Path outputDir) {
		this.jdbc = jdbc;
		this.outputDir = outputDir;
	}

	@Override
	public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws IOException {
		StepExecution current = contribution.getStepExecution();
		String report = createReport(current.getJobExecution(), current.getStepName());
		log.info("Import finished\n{}", report);
		Files.createDirectories(outputDir);
		Files.writeString(outputDir.resolve(FILE_NAME), report);
		return RepeatStatus.FINISHED;
	}

	private String createReport(JobExecution job, String reportStepName) {
		StringBuilder report = new StringBuilder("# Olist import report\n");

		report.append("\n## Rows per table\n\n| Table | Rows |\n|---|---:|\n");
		DOMAIN_TABLES.forEach(table -> appendCount(report, table, "SELECT count(*) FROM " + table));

		report.append("\n## Data quality (imported unchanged)\n\n| Issue | Rows |\n|---|---:|\n");
		DATA_QUALITY.forEach((issue, sql) -> appendCount(report, issue, sql));

		report.append("\n## Valid rows left out because a related row is missing\n\n| Reason | Rows |\n|---|---:|\n");
		LEFT_OUT.forEach((reason, sql) -> appendCount(report, reason, sql));

		report.append("\n## Steps\n\n| Step | Read | Written | Skipped | Seconds |\n|---|---:|---:|---:|---:|\n");
		job.getStepExecutions()
			.stream()
			.filter(step -> !step.getStepName().equals(reportStepName)) // still running
			.forEach(step -> appendStep(report, step));
		return report.toString();
	}

	private void appendCount(StringBuilder report, String label, String sql) {
		report.append("| %s | %d |\n".formatted(label, jdbc.queryForObject(sql, Long.class)));
	}

	private static void appendStep(StringBuilder report, StepExecution step) {
		// Spring Batch does not count unparseable lines as read; adding them makes read = written + skipped.
		long read = step.getReadCount() + step.getReadSkipCount();
		double seconds = Duration.between(step.getStartTime(), step.getEndTime()).toMillis() / 1000.0;
		report.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %.2f |\n", step.getStepName(), read,
				step.getWriteCount(), step.getSkipCount(), seconds));
	}

	/** Like Map.of, but keeps the order of the entries. */
	private static Map<String, String> ordered(String... labelsAndSql) {
		Map<String, String> map = new LinkedHashMap<>();
		for (int i = 0; i < labelsAndSql.length; i += 2) {
			map.put(labelsAndSql[i], labelsAndSql[i + 1]);
		}
		return map;
	}

}
