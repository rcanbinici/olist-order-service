package io.github.rcanbinici.orders.dataimport;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;

/** The kinds of CSV values. Each accepts only what its domain column can store, so the transform cannot fail on it. */
enum FieldType {

	ID("a 32-character hex id", matches("[0-9a-f]{32}")),
	TEXT("text of at most 100 characters", value -> value.length() <= 100),
	ZIP_CODE_PREFIX("a 5-digit zip code prefix", matches("[0-9]{5}")),
	STATE("a 2-letter state", matches("[A-Z]{2}")),
	INTEGER("a non-negative integer", matches("[0-9]{1,9}")),
	MONEY("a non-negative amount", matches("[0-9]{1,10}(\\.[0-9]{1,2})?")),
	TIMESTAMP("a yyyy-MM-dd HH:mm:ss timestamp", FieldType::isTimestamp),
	ORDER_STATUS("a known order status", oneOf(Arrays.stream(OrderStatus.values()).map(OrderStatus::getValue)
		.collect(Collectors.toSet()))),
	PAYMENT_TYPE("a known payment type", oneOf(Arrays.stream(PaymentType.values()).map(PaymentType::getValue)
		.collect(Collectors.toSet())));

	private final String description;

	private final Predicate<String> rule;

	FieldType(String description, Predicate<String> rule) {
		this.description = description;
		this.rule = rule;
	}

	boolean accepts(String value) {
		return rule.test(value);
	}

	String description() {
		return description;
	}

	private static Predicate<String> matches(String regex) {
		return Pattern.compile(regex).asMatchPredicate();
	}

	private static Predicate<String> oneOf(Set<String> values) {
		return values::contains;
	}

	private static boolean isTimestamp(String value) {
		try {
			LocalDateTime.parse(value, TimestampFormat.STRICT);
			return true;
		}
		catch (DateTimeParseException ex) {
			return false;
		}
	}

	// A nested class, because enum constants are created before the enum's own static fields.
	private static final class TimestampFormat {

		// Strict, so that dates such as February 30 are rejected instead of adjusted.
		static final DateTimeFormatter STRICT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
			.withResolverStyle(ResolverStyle.STRICT);

	}

}
