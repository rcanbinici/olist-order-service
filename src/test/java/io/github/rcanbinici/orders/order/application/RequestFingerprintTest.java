package io.github.rcanbinici.orders.order.application;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.shared.Address;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RequestFingerprintTest {

	private static final String CUSTOMER = "a".repeat(32);

	private static final String PRODUCT = "b".repeat(32);

	private static final String SELLER = "c".repeat(32);

	private static final String OTHER = "d".repeat(32);

	private static final Address ADDRESS = new Address("01310", "são paulo", "SP");

	private static final Instant LIMIT = Instant.parse("2026-01-20T00:00:00.123456Z");

	private static final CreateOrderCommand.Line LINE = line(PRODUCT, SELLER, "10.00", "2.50", LIMIT);

	private static final CreateOrderCommand.Line SECOND_LINE = line(PRODUCT, SELLER, "20.00", "0.00", null);

	private static final CreateOrderCommand.Payment PAYMENT = payment(PaymentType.CREDIT_CARD, 3, "32.50");

	private static final CreateOrderCommand COMMAND = command(CUSTOMER, ADDRESS, List.of(LINE, SECOND_LINE),
			List.of(PAYMENT));

	/**
	 * The SHA-256 of the canonical JSON, calculated outside Java: the fields in the order of the record components,
	 * enum constants by name, amounts with two decimals. If it changes, clients that retry a request across the
	 * deployment get a 422 for up to 24 hours.
	 */
	@Test
	void theFingerprintIsStable() {
		assertThat(RequestFingerprint.of(COMMAND)).isEqualTo("7e8236332fa451fc7e9cd92e91f8e57c3ddaacabdaeb00e29014c75d31d9fcca");
	}

	@Test
	void theNotationOfAmountsAndTimesDoesNotMatter() {
		Instant sameLimit = OffsetDateTime.parse("2026-01-19T21:00:00.123456789-03:00").toInstant();
		CreateOrderCommand same = command(CUSTOMER, ADDRESS,
				List.of(line(PRODUCT, SELLER, "1E+1", "2.5", sameLimit), line(PRODUCT, SELLER, "20", "0", null)),
				List.of(payment(PaymentType.CREDIT_CARD, 3, "32.5")));

		assertThat(RequestFingerprint.of(same)).isEqualTo(RequestFingerprint.of(COMMAND));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource
	void everyFieldMatters(String field, CreateOrderCommand different) {
		assertThat(RequestFingerprint.of(different)).isNotEqualTo(RequestFingerprint.of(COMMAND));
	}

	static Stream<Arguments> everyFieldMatters() {
		return Stream.of(
				Arguments.of("customer", command(OTHER, ADDRESS, List.of(LINE, SECOND_LINE), List.of(PAYMENT))),
				Arguments.of("no address", command(CUSTOMER, null, List.of(LINE, SECOND_LINE), List.of(PAYMENT))),
				Arguments.of("zip code", withAddress(new Address("01311", "são paulo", "SP"))),
				Arguments.of("city", withAddress(new Address("01310", "sao paulo", "SP"))),
				Arguments.of("state", withAddress(new Address("01310", "são paulo", "RJ"))),
				Arguments.of("product", withFirstLine(line(OTHER, SELLER, "10.00", "2.50", LIMIT))),
				Arguments.of("seller", withFirstLine(line(PRODUCT, OTHER, "10.00", "2.50", LIMIT))),
				Arguments.of("price", withFirstLine(line(PRODUCT, SELLER, "10.01", "2.50", LIMIT))),
				Arguments.of("freight", withFirstLine(line(PRODUCT, SELLER, "10.00", "2.51", LIMIT))),
				Arguments.of("price and freight swapped", withFirstLine(line(PRODUCT, SELLER, "2.50", "10.00", LIMIT))),
				Arguments.of("shipping limit",
						withFirstLine(line(PRODUCT, SELLER, "10.00", "2.50", LIMIT.plusNanos(1_000)))),
				Arguments.of("no shipping limit", withFirstLine(line(PRODUCT, SELLER, "10.00", "2.50", null))),
				Arguments.of("one line less", command(CUSTOMER, ADDRESS, List.of(LINE), List.of(PAYMENT))),
				Arguments.of("order of the lines",
						command(CUSTOMER, ADDRESS, List.of(SECOND_LINE, LINE), List.of(PAYMENT))),
				Arguments.of("payment type", withPayments(payment(PaymentType.DEBIT_CARD, 3, "32.50"))),
				Arguments.of("installments", withPayments(payment(PaymentType.CREDIT_CARD, 4, "32.50"))),
				Arguments.of("amount", withPayments(payment(PaymentType.CREDIT_CARD, 3, "32.51"))),
				Arguments.of("one payment more",
						withPayments(PAYMENT, payment(PaymentType.VOUCHER, 1, "0.00"))));
	}

	private static CreateOrderCommand withAddress(Address address) {
		return command(CUSTOMER, address, List.of(LINE, SECOND_LINE), List.of(PAYMENT));
	}

	private static CreateOrderCommand withFirstLine(CreateOrderCommand.Line line) {
		return command(CUSTOMER, ADDRESS, List.of(line, SECOND_LINE), List.of(PAYMENT));
	}

	private static CreateOrderCommand withPayments(CreateOrderCommand.Payment... payments) {
		return command(CUSTOMER, ADDRESS, List.of(LINE, SECOND_LINE), List.of(payments));
	}

	private static CreateOrderCommand command(String customerId, Address address, List<CreateOrderCommand.Line> lines,
			List<CreateOrderCommand.Payment> payments) {
		return new CreateOrderCommand(customerId, address, lines, payments);
	}

	private static CreateOrderCommand.Line line(String productId, String sellerId, String price, String freightValue,
			Instant shippingLimitAt) {
		return new CreateOrderCommand.Line(productId, sellerId, money(price), money(freightValue), shippingLimitAt);
	}

	private static CreateOrderCommand.Payment payment(PaymentType type, int installments, String amount) {
		return new CreateOrderCommand.Payment(type, installments, money(amount));
	}

}
