package io.github.rcanbinici.orders.dataimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class StagingRowValidatorTest {

	private static final String ID = "0123456789abcdef0123456789abcdef";

	private static final StagingRow ORDER = new StagingRow(2, List.of(ID, ID, "delivered", "2017-01-15 10:00:00",
			"2017-01-15 11:00:00", "2017-01-16 10:00:00", "2017-01-20 10:00:00", "2017-02-01 00:00:00"));

	private static final StagingRow PAYMENT = new StagingRow(2, List.of(ID, "1", "credit_card", "3", "99.90"));

	private final StagingRowValidator orders = new StagingRowValidator(StagingFile.ORDERS);

	private final StagingRowValidator payments = new StagingRowValidator(StagingFile.PAYMENTS);

	@Test
	void returnsAValidRowUnchanged() {
		assertThat(orders.process(ORDER)).isSameAs(ORDER);
		assertThat(payments.process(PAYMENT)).isSameAs(PAYMENT);
	}

	@Test
	void acceptsEmptyOptionalFields() {
		StagingRow row = with(with(with(ORDER, 4, ""), 5, ""), 6, "");

		assertThat(orders.process(row)).isSameAs(row);
	}

	@Test
	void acceptsAProductWithoutCategoryAndMeasures() {
		StagingRow row = new StagingRow(2, List.of(ID, "", "", "", "", "", "", "", ""));

		assertThat(new StagingRowValidator(StagingFile.PRODUCTS).process(row)).isSameAs(row);
	}

	@ParameterizedTest
	@CsvSource({ "0, order_id", "1, customer_id", "2, order_status", "3, order_purchase_timestamp",
			"7, order_estimated_delivery_date" })
	void rejectsAnEmptyRequiredField(int index, String column) {
		assertRejected(orders, with(ORDER, index, ""), column + " is empty");
	}

	@Test
	void rejectsAnOptionalFieldWithOnlySpaces() {
		assertRejected(orders, with(ORDER, 4, " "), "order_approved_at contains only spaces");
	}

	@ParameterizedTest
	@ValueSource(strings = { "abc", "0123456789abcdef0123456789abcde", "0123456789abcdef0123456789abcdefa",
			"0123456789abcdef0123456789abcdeg" })
	void rejectsAnInvalidId(String id) {
		assertRejected(orders, with(ORDER, 0, id), "order_id is not a 32-character hex id");
	}

	@ParameterizedTest
	@ValueSource(strings = { "not-a-date", "2017-01-15", "2017-01-15T10:00:00", "2017-02-30 10:00:00",
			"2017-01-15 25:00:00" })
	void rejectsAnInvalidTimestamp(String timestamp) {
		assertRejected(orders, with(ORDER, 3, timestamp), "order_purchase_timestamp is not");
		assertRejected(orders, with(ORDER, 4, timestamp), "order_approved_at is not");
	}

	@ParameterizedTest
	@ValueSource(strings = { "one", "1.5", "-1" })
	void rejectsAnInvalidInteger(String number) {
		assertRejected(payments, with(PAYMENT, 1, number), "payment_sequential is not");
	}

	@ParameterizedTest
	@ValueSource(strings = { "free", "1,50", "-1.00", "1.005" })
	void rejectsAnInvalidAmount(String amount) {
		assertRejected(payments, with(PAYMENT, 4, amount), "payment_value is not");
	}

	@Test
	void rejectsAnUnknownOrderStatusAndPaymentType() {
		assertRejected(orders, with(ORDER, 2, "lost"), "order_status is not a known order status: 'lost'");
		assertRejected(payments, with(PAYMENT, 2, "cash"), "payment_type is not a known payment type: 'cash'");
	}

	private static void assertRejected(StagingRowValidator validator, StagingRow row, String reason) {
		assertThatThrownBy(() -> validator.process(row)).isInstanceOf(InvalidRowException.class)
			.hasMessageStartingWith(reason);
	}

	private static StagingRow with(StagingRow row, int index, String value) {
		List<String> values = new ArrayList<>(row.values());
		values.set(index, value);
		return new StagingRow(row.lineNumber(), values);
	}

}
