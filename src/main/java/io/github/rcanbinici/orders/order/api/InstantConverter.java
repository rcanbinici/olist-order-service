package io.github.rcanbinici.orders.order.api;

import java.time.Instant;

import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/** Accepts only ISO-8601. Spring's default would also read a plain number such as "2018" as milliseconds since 1970. */
@Component
class InstantConverter implements Converter<String, Instant> {

	@Override
	public Instant convert(String value) {
		return Instant.parse(value);
	}

}
