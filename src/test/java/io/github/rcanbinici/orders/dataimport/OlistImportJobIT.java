package io.github.rcanbinici.orders.dataimport;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.rcanbinici.orders.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.test.JobOperatorTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Imports the synthetic files in olist-sample. Each test gets a fresh copy of them and empty domain tables. */
@SpringBootTest(properties = "spring.batch.job.enabled=false") // the tests start the job themselves
@SpringBatchTest
@ActiveProfiles("import")
@Import(TestcontainersConfiguration.class)
class OlistImportJobIT {

	private static final Path SAMPLE = Path.of("src/test/resources/olist-sample");

	private static final String ORDER_1 = id('a', 1);

	private static final String ORDER_2 = id('a', 2);

	private static final String ORDER_3 = id('a', 3);

	private static final String ORDER_4 = id('a', 4);

	private static final String REJECTED_ORDER = id('a', 5);

	private static final String RETURNING_CUSTOMER = id('c', 1);

	@TempDir
	static Path inputDir;

	@TempDir
	static Path outputDir;

	private final JobOperatorTestUtils jobs;

	private final JdbcTemplate jdbc;

	private JobExecution execution;

	@Autowired
	OlistImportJobIT(JobOperatorTestUtils jobs, JdbcTemplate jdbc) {
		this.jobs = jobs;
		this.jdbc = jdbc;
	}

	@DynamicPropertySource
	static void directories(DynamicPropertyRegistry registry) {
		registry.add("app.import.input-dir", () -> inputDir);
		registry.add("app.import.output-dir", () -> outputDir);
	}

	@BeforeEach
	void resetFilesAndTables() throws IOException {
		for (StagingFile file : StagingFile.values()) {
			Files.copy(SAMPLE.resolve(file.fileName()), inputDir.resolve(file.fileName()),
					StandardCopyOption.REPLACE_EXISTING);
		}
		jdbc.execute("TRUNCATE category, product, seller, customer, orders, order_line, payment, idempotency_key");
	}

	@Test
	void importsTheSample() throws Exception {
		runSuccessfully();

		assertThat(tableCounts()).isEqualTo(expectedCounts());
	}

	/** The files are history, not changes that other services should react to. */
	@Test
	void theImportWritesNoEvents() throws Exception {
		runSuccessfully();

		assertThat(count("orders")).isPositive();
		assertThat(count("outbox_event")).isZero();
	}

	@Test
	void secondRunChangesNothing() throws Exception {
		runSuccessfully();
		Map<String, List<Map<String, Object>>> first = tableContents();

		runSuccessfully();

		assertThat(tableCounts()).isEqualTo(expectedCounts());
		assertThat(tableContents()).isEqualTo(first);
	}

	@Test
	void returningCustomerHasTheNewestAddressAndBothOrders() throws Exception {
		runSuccessfully();

		assertThat(jdbc.queryForMap("SELECT zip_code_prefix, city, state FROM customer WHERE id = ?",
				RETURNING_CUSTOMER))
			.containsEntry("zip_code_prefix", "20040")
			.containsEntry("city", "rio de janeiro")
			.containsEntry("state", "RJ");
		assertThat(jdbc.queryForList("SELECT id FROM orders WHERE customer_id = ? ORDER BY id", String.class,
				RETURNING_CUSTOMER))
			.containsExactly(ORDER_1, ORDER_2);
		// The older order keeps the address it was delivered to.
		assertThat(jdbc.queryForMap("SELECT * FROM orders WHERE id = ?", ORDER_1))
			.containsEntry("source_customer_id", id('b', 1))
			.containsEntry("delivery_zip_code_prefix", "01310")
			.containsEntry("delivery_city", "sao paulo")
			.containsEntry("delivery_state", "SP")
			.containsEntry("version", 0L);
	}

	@Test
	void keepsTheOriginalPaymentSequence() throws Exception {
		runSuccessfully();

		assertThat(jdbc.queryForList("SELECT sequence FROM payment WHERE order_id = ?", Integer.class, ORDER_3))
			.containsExactly(2);
	}

	@Test
	void importsAnOrderWithoutItemsAndAProductWithoutCategory() throws Exception {
		runSuccessfully();

		assertThat(count("orders WHERE id = '" + ORDER_4 + "'")).isEqualTo(1);
		assertThat(count("order_line WHERE order_id = '" + ORDER_4 + "'")).isZero();
		assertThat(jdbc.queryForMap("SELECT category_name, name_length, weight_g FROM product WHERE id = ?",
				id('d', 2)))
			.containsEntry("category_name", null)
			.containsEntry("name_length", null)
			.containsEntry("weight_g", 300);
	}

	@Test
	void importsEveryCategoryWithItsTranslationIfThereIsOne() throws Exception {
		runSuccessfully();

		Map<String, String> categories = new LinkedHashMap<>();
		jdbc.query("SELECT name, name_en FROM category", row -> {
			categories.put(row.getString("name"), row.getString("name_en"));
		});
		assertThat(categories).hasSize(3)
			.containsEntry("perfumaria", "perfumery")
			.containsEntry("brinquedos", "toys")
			.containsEntry("categoria_sem_traducao", null);
	}

	@Test
	void convertsTimestampsWithDaylightSavingRules() throws Exception {
		runSuccessfully();

		assertThat(purchasedAt(ORDER_1)).isEqualTo(Instant.parse("2017-01-15T12:00:00Z"));
		assertThat(purchasedAt(ORDER_2)).isEqualTo(Instant.parse("2017-07-15T13:00:00Z"));
	}

	@Test
	void skipsAndRecordsTheMalformedRow() throws Exception {
		runSuccessfully();

		assertThat(execution.getStepExecutions()).filteredOn(StepExecution::getStepName, "load-orders")
			.singleElement()
			.satisfies(step -> {
				assertThat(step.getReadCount()).isEqualTo(5);
				assertThat(step.getWriteCount()).isEqualTo(4);
				assertThat(step.getSkipCount()).isEqualTo(1);
			});
		assertThat(count("orders WHERE id = '" + REJECTED_ORDER + "'")).isZero();
		assertThat(rejects()).containsExactly("file,line_number,reason",
				"olist_orders_dataset.csv,6,\"order_purchase_timestamp is not a yyyy-MM-dd HH:mm:ss timestamp: 'not-a-date'\"");
	}

	@Test
	void skipsAndRecordsALineWithTooFewColumns() throws Exception {
		Files.writeString(inputDir.resolve(StagingFile.SELLERS.fileName()), "\"" + id('e', 3) + "\",12345\n",
				StandardOpenOption.APPEND);

		runSuccessfully();

		assertThat(count("seller")).isEqualTo(2);
		assertThat(rejects()).anySatisfy(line -> assertThat(line).startsWith("olist_sellers_dataset.csv,4,"));
		assertThat(report()).contains("| load-sellers | 3 | 2 | 1 |");
	}

	@Test
	void writesTheReport() throws Exception {
		runSuccessfully();

		assertThat(report()).contains("| orders | 4 |", "| order_line | 4 |", "| payment | 5 |",
				"| Orders handed to the carrier before purchase | 1 |",
				"| Orders delivered before they were handed to the carrier | 1 |",
				"| Orders with status delivered but no delivery date | 1 |",
				// All of these belong to the rejected order.
				"| Customer rows without an imported order | 1 |",
				"| Orders without a customer row | 0 |",
				"| Order items without an imported order, product or seller | 1 |",
				"| Payments without an imported order | 1 |",
				"| load-orders | 5 | 4 | 1 |");
	}

	@Test
	void failsBeforeTheFirstStepWhenFilesAreMissing() throws Exception {
		Files.delete(inputDir.resolve(StagingFile.ORDERS.fileName()));
		Files.delete(inputDir.resolve(StagingFile.SELLERS.fileName()));

		execution = jobs.startJob();

		assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
		assertThat(execution.getStepExecutions()).isEmpty();
		assertThat(execution.getAllFailureExceptions()).singleElement()
			.satisfies(failure -> assertThat(failure)
				.hasMessageEndingWith(": olist_orders_dataset.csv, olist_sellers_dataset.csv"));
	}

	// Does not return the execution: @SpringBatchTest calls every method of the test class that returns a
	// JobExecution or StepExecution before each test, to set up its job and step scopes.
	private void runSuccessfully() throws Exception {
		execution = jobs.startJob();
		assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
	}

	private static Map<String, Long> expectedCounts() {
		return Map.of("category", 3L, "product", 3L, "seller", 2L, "customer", 3L, "orders", 4L, "order_line", 4L,
				"payment", 5L);
	}

	private Map<String, Long> tableCounts() {
		Map<String, Long> counts = new LinkedHashMap<>();
		expectedCounts().keySet().forEach(table -> counts.put(table, count(table)));
		return counts;
	}

	private Map<String, List<Map<String, Object>>> tableContents() {
		Map<String, List<Map<String, Object>>> contents = new LinkedHashMap<>();
		expectedCounts().keySet()
			.forEach(table -> contents.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1, 2")));
		return contents;
	}

	private long count(String tableAndCondition) {
		return jdbc.queryForObject("SELECT count(*) FROM " + tableAndCondition, Long.class);
	}

	private Instant purchasedAt(String orderId) {
		return jdbc.queryForObject("SELECT purchased_at FROM orders WHERE id = ?",
				(row, rowNumber) -> row.getTimestamp(1).toInstant(), orderId);
	}

	private static List<String> rejects() throws IOException {
		return Files.readAllLines(outputDir.resolve(RejectsFile.FILE_NAME));
	}

	private static String report() throws IOException {
		return Files.readString(outputDir.resolve(ReportTasklet.FILE_NAME));
	}

	/** The sample's ids: a letter for the kind of record, zeros and a number. */
	private static String id(char kind, int number) {
		return kind + "%031d".formatted(number);
	}

}
