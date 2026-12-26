package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OlistDataTest {

	@TempDir
	private Path directory;

	private OlistData data;

	@BeforeEach
	void writeFiles() throws IOException {
		data = new OlistData(OlistFiles.writeTo(directory));
	}

	@Test
	void joinsTheFilesIntoOrders() {
		OlistOrder order = data.read(null, null, 1).getFirst();

		// Sao Paulo is three hours behind UTC in May. Lines and payments are in the order of their numbers.
		assertThat(order).isEqualTo(new OlistOrder("o1", "person1", OrderStatus.DELIVERED,
				Instant.parse("2017-05-01T03:00:00Z"), Instant.parse("2017-05-01T04:00:00Z"),
				Instant.parse("2017-05-02T03:00:00Z"), Instant.parse("2017-05-04T03:00:00Z"),
				List.of(new OlistOrder.Line("product1", "seller1", new BigDecimal("10.00"), new BigDecimal("1.00")),
						new OlistOrder.Line("product2", "seller1", new BigDecimal("20.00"), new BigDecimal("1.50"))),
				List.of(new OlistOrder.Payment("credit_card", 3, new BigDecimal("30.00")),
						new OlistOrder.Payment("voucher", 1, new BigDecimal("2.50")))));
	}

	@Test
	void selectsTheEarliestPurchasesOfTheGivenDays() {
		assertThat(ids(null, null, 10)).containsExactly("o1", "o2", "o3", "o4");
		assertThat(ids(null, null, 2)).containsExactly("o1", "o2");
		assertThat(ids("2017-05-02", null, 10)).containsExactly("o3", "o4");
		assertThat(ids("2017-05-01", "2017-05-03", 10)).containsExactly("o1", "o2", "o3");
		assertThat(ids("2017-05-03", "2017-05-04", 10)).containsExactly("o4");
	}

	@Test
	void namesAMissingFile() throws IOException {
		Files.delete(directory.resolve("olist_customers_dataset.csv"));

		assertThatExceptionOfType(ReplayException.class).isThrownBy(() -> data.read(null, null, 1))
			.withMessageContaining("olist_customers_dataset.csv")
			.withMessageContaining("--data-dir");
	}

	private List<String> ids(String from, String to, int limit) {
		return data.read(from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to), limit)
			.stream()
			.map(OlistOrder::id)
			.toList();
	}

}
