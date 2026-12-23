package io.github.rcanbinici.orders.order.api;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JavaType;

/** Documents the domain enums with their JSON values; springdoc would list the Java constant names. */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

	@Bean
	ModelConverter enumValuesConverter() {
		return (type, context, chain) -> {
			Class<?> rawClass = rawClass(type.getType());
			if (rawClass == OrderStatus.class) {
				return stringSchema(Arrays.stream(OrderStatus.values()).map(OrderStatus::getValue));
			}
			if (rawClass == PaymentType.class) {
				boolean definedOnly = hasAnnotation(type.getCtxAnnotations(), DefinedPaymentType.class);
				return stringSchema(Arrays.stream(PaymentType.values())
					.filter(value -> !(definedOnly && value == PaymentType.NOT_DEFINED))
					.map(PaymentType::getValue));
			}
			return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
		};
	}

	private static Class<?> rawClass(Type type) {
		if (type instanceof JavaType javaType) {
			return javaType.getRawClass();
		}
		return type instanceof Class<?> javaClass ? javaClass : null;
	}

	private static boolean hasAnnotation(Annotation[] annotations, Class<? extends Annotation> type) {
		return annotations != null && Arrays.stream(annotations).anyMatch(type::isInstance);
	}

	private static Schema<?> stringSchema(Stream<String> values) {
		List<String> allowed = values.toList();
		StringSchema schema = new StringSchema();
		schema.setEnum(allowed);
		return schema;
	}

}
