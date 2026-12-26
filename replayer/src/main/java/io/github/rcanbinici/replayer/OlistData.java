package io.github.rcanbinici.replayer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/** Reads historical orders from the Olist CSV files. */
class OlistData {

	/** The times in the files are local to Sao Paulo, as in the service's import. */
	static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

	private static final CSVFormat FORMAT = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get();

	private final Path directory;

	OlistData(Path directory) {
		this.directory = directory;
	}

	/**
	 * Returns the earliest purchases first.
	 * @param from the first purchase day, or null
	 * @param to the day after the last purchase day, or null
	 */
	List<OlistOrder> read(LocalDate from, LocalDate to, int limit) {
		Instant start = from == null ? Instant.MIN : from.atStartOfDay(ZONE).toInstant();
		Instant end = to == null ? Instant.MAX : to.atStartOfDay(ZONE).toInstant();
		List<Row> rows = new ArrayList<>();
		forEachRecord("olist_orders_dataset.csv", csv -> {
			Row row = Row.from(csv);
			if (!row.purchasedAt().isBefore(start) && row.purchasedAt().isBefore(end)) {
				rows.add(row);
			}
		});
		rows.sort(Comparator.comparing(Row::purchasedAt).thenComparing(Row::id));
		List<Row> selected = rows.subList(0, Math.min(limit, rows.size()));

		Map<String, String> persons = readPersons(selected);
		Map<String, List<CSVRecord>> lines = readChildren("olist_order_items_dataset.csv", "order_item_id", selected);
		Map<String, List<CSVRecord>> payments = readChildren("olist_order_payments_dataset.csv", "payment_sequential",
				selected);
		return selected.stream()
			.map(row -> new OlistOrder(row.id(), persons.get(row.customerId()), row.status(), row.purchasedAt(),
					row.approvedAt(), row.shippedAt(), row.deliveredAt(),
					lines.get(row.id()).stream().map(OlistData::line).toList(),
					payments.get(row.id()).stream().map(OlistData::payment).toList()))
			.toList();
	}

	/** The customer id of an order is new for every order; only the customers file says which person it was. */
	private Map<String, String> readPersons(List<Row> orders) {
		Map<String, String> persons = new HashMap<>();
		orders.forEach(order -> persons.put(order.customerId(), null));
		forEachRecord("olist_customers_dataset.csv", csv -> {
			if (persons.containsKey(csv.get("customer_id"))) {
				persons.put(csv.get("customer_id"), csv.get("customer_unique_id"));
			}
		});
		return persons;
	}

	private Map<String, List<CSVRecord>> readChildren(String file, String position, List<Row> orders) {
		Map<String, List<CSVRecord>> children = new HashMap<>();
		orders.forEach(order -> children.put(order.id(), new ArrayList<>()));
		forEachRecord(file, csv -> {
			List<CSVRecord> siblings = children.get(csv.get("order_id"));
			if (siblings != null) {
				siblings.add(csv);
			}
		});
		children.values().forEach(list -> list.sort(Comparator.comparingInt(csv -> Integer.parseInt(csv.get(position)))));
		return children;
	}

	private void forEachRecord(String name, Consumer<CSVRecord> consumer) {
		Path file = directory.resolve(name);
		if (!Files.isRegularFile(file)) {
			throw new ReplayException("There is no file %s; see the option --data-dir".formatted(file));
		}
		try (CSVParser parser = CSVParser.parse(file, StandardCharsets.UTF_8, FORMAT)) {
			parser.forEach(consumer);
		}
		catch (IOException | UncheckedIOException ex) {
			throw new ReplayException("Cannot read " + file, ex);
		}
	}

	private static OlistOrder.Line line(CSVRecord csv) {
		return new OlistOrder.Line(csv.get("product_id"), csv.get("seller_id"), new BigDecimal(csv.get("price")),
				new BigDecimal(csv.get("freight_value")));
	}

	private static OlistOrder.Payment payment(CSVRecord csv) {
		return new OlistOrder.Payment(csv.get("payment_type"), Integer.parseInt(csv.get("payment_installments")),
				new BigDecimal(csv.get("payment_value")));
	}

	private static Instant time(String text) {
		return text.isEmpty() ? null : LocalDateTime.parse(text, TIMESTAMP).atZone(ZONE).toInstant();
	}

	private record Row(String id, String customerId, OrderStatus status, Instant purchasedAt, Instant approvedAt,
			Instant shippedAt, Instant deliveredAt) {

		static Row from(CSVRecord csv) {
			return new Row(csv.get("order_id"), csv.get("customer_id"), OrderStatus.fromValue(csv.get("order_status")),
					time(csv.get("order_purchase_timestamp")), time(csv.get("order_approved_at")),
					time(csv.get("order_delivered_carrier_date")), time(csv.get("order_delivered_customer_date")));
		}

	}

}
