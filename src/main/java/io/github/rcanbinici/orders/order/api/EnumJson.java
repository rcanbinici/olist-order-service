package io.github.rcanbinici.orders.order.api;

import java.util.function.Function;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;

/** Reads and writes the domain enums as their stored values, so the domain needs no Jackson annotations. */
@JacksonComponent
class EnumJson {

	static class OrderStatusSerializer extends ValueSerializer<OrderStatus> {

		@Override
		public void serialize(OrderStatus status, JsonGenerator generator, SerializationContext context) {
			generator.writeString(status.getValue());
		}

	}

	static class PaymentTypeSerializer extends ValueSerializer<PaymentType> {

		@Override
		public void serialize(PaymentType type, JsonGenerator generator, SerializationContext context) {
			generator.writeString(type.getValue());
		}

	}

	static class OrderStatusDeserializer extends ValueDeserializer<OrderStatus> {

		@Override
		public OrderStatus deserialize(JsonParser parser, DeserializationContext context) {
			return read(parser, context, OrderStatus.class, OrderStatus::fromValue);
		}

	}

	static class PaymentTypeDeserializer extends ValueDeserializer<PaymentType> {

		@Override
		public PaymentType deserialize(JsonParser parser, DeserializationContext context) {
			return read(parser, context, PaymentType.class, PaymentType::fromValue);
		}

	}

	// Only strings: Jackson's own enum support would also accept a number as the position of the constant.
	private static <E> E read(JsonParser parser, DeserializationContext context, Class<E> type,
			Function<String, E> fromValue) {
		if (!parser.hasToken(JsonToken.VALUE_STRING)) {
			return type.cast(context.handleUnexpectedToken(type, parser));
		}
		String value = parser.getString();
		try {
			return fromValue.apply(value);
		}
		catch (IllegalArgumentException ex) {
			throw context.weirdStringException(value, type, ex.getMessage());
		}
	}

}
