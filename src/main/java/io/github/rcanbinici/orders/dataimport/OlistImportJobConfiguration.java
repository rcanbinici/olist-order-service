package io.github.rcanbinici.orders.dataimport;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.builder.SimpleJobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.item.database.JdbcBatchItemWriter;
import org.springframework.batch.infrastructure.item.database.builder.JdbcBatchItemWriterBuilder;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.FlatFileParseException;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.infrastructure.item.file.transform.DelimitedLineTokenizer;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** The job: empty the staging tables, load each CSV file into its table, fill the domain tables, report. */
@Configuration(proxyBeanMethods = false)
@Profile("import")
@EnableConfigurationProperties(ImportProperties.class)
class OlistImportJobConfiguration {

	private final JobRepository jobRepository;

	private final PlatformTransactionManager transactionManager;

	private final DataSource dataSource;

	private final JdbcTemplate jdbc;

	private final ImportProperties properties;

	OlistImportJobConfiguration(JobRepository jobRepository, PlatformTransactionManager transactionManager,
			DataSource dataSource, JdbcTemplate jdbc, ImportProperties properties) {
		this.jobRepository = jobRepository;
		this.transactionManager = transactionManager;
		this.dataSource = dataSource;
		this.jdbc = jdbc;
		this.properties = properties;
	}

	@Bean
	Job olistImportJob() {
		RejectsFile rejects = new RejectsFile(properties.outputDir());
		SimpleJobBuilder job = new JobBuilder("olistImportJob", jobRepository)
			.incrementer(new RunIdIncrementer()) // a new run id each time, so the job can be repeated
			.listener(new ImportStartListener(properties.inputDir(), rejects))
			.start(taskletStep("truncateStaging", truncateStaging()));
		for (StagingFile file : StagingFile.values()) {
			job.next(loadStep(file, rejects));
		}
		return job.next(taskletStep("transform", new TransformTasklet(jdbc)))
			.next(taskletStep("report", new ReportTasklet(jdbc, properties.outputDir())))
			.build();
	}

	private Step taskletStep(String name, Tasklet tasklet) {
		return new StepBuilder(name, jobRepository).tasklet(tasklet, transactionManager).build();
	}

	private Tasklet truncateStaging() {
		String tables = Arrays.stream(StagingFile.values())
			.map(StagingFile::qualifiedTableName)
			.collect(Collectors.joining(", "));
		return (contribution, chunkContext) -> {
			jdbc.execute("TRUNCATE " + tables);
			return RepeatStatus.FINISHED;
		};
	}

	private Step loadStep(StagingFile file, RejectsFile rejects) {
		return new StepBuilder(file.stepName(), jobRepository)
			.<StagingRow, StagingRow>chunk(properties.chunkSize())
			.transactionManager(transactionManager)
			.reader(reader(file))
			.processor(new StagingRowValidator(file))
			.writer(writer(file))
			.faultTolerant()
			.skip(FlatFileParseException.class, InvalidRowException.class)
			.skipLimit(properties.skipLimit())
			.skipListener(new RejectedRowListener(file, rejects))
			.build();
	}

	private FlatFileItemReader<StagingRow> reader(StagingFile file) {
		DelimitedLineTokenizer tokenizer = new DelimitedLineTokenizer();
		// With names set, the tokenizer rejects lines that have a different number of columns.
		tokenizer.setNames(file.columns().stream().map(StagingFile.Column::name).toArray(String[]::new));
		return new FlatFileItemReaderBuilder<StagingRow>()
			.resource(new FileSystemResource(properties.inputDir().resolve(file.fileName())))
			.encoding("UTF-8")
			.bufferedReaderFactory(new BomStrippingReaderFactory())
			.linesToSkip(1)
			.lineMapper((line, lineNumber) -> new StagingRow(lineNumber,
					List.of(tokenizer.tokenize(line).getValues())))
			.saveState(false) // every run starts from empty staging tables, so there is nothing to resume
			.build();
	}

	private JdbcBatchItemWriter<StagingRow> writer(StagingFile file) {
		return new JdbcBatchItemWriterBuilder<StagingRow>()
			.dataSource(dataSource)
			.sql(file.insertSql())
			.itemPreparedStatementSetter((row, statement) -> {
				statement.setInt(1, row.lineNumber());
				for (int i = 0; i < row.values().size(); i++) {
					statement.setString(i + 2, row.values().get(i));
				}
			})
			.build();
	}

}
