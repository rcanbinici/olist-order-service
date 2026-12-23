package io.github.rcanbinici.orders.dataimport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Fills the domain tables from the staging tables. The step runs it in one transaction. */
class TransformTasklet implements Tasklet {

	private static final Logger log = LoggerFactory.getLogger(TransformTasklet.class);

	/** In foreign-key order: parents before children. */
	private static final List<String> SCRIPTS = List.of("01_category.sql", "02_product.sql", "03_seller.sql",
			"04_customer.sql", "05_orders.sql", "06_order_line.sql", "07_payment.sql");

	private final JdbcTemplate jdbc;

	TransformTasklet(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws IOException {
		for (String script : SCRIPTS) {
			String sql = new ClassPathResource("import/" + script).getContentAsString(StandardCharsets.UTF_8);
			int inserted = jdbc.update(sql);
			contribution.incrementWriteCount(inserted);
			log.info("{}: {} new rows", script, inserted);
		}
		return RepeatStatus.FINISHED;
	}

}
