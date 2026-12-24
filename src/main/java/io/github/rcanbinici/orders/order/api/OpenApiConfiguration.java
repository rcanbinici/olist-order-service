package io.github.rcanbinici.orders.order.api;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JavaType;

@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

	static final String SECURITY_SCHEME = "keycloak";

	/** Lets Swagger UI log in at the realm that issues the tokens. */
	@Bean
	OpenAPI openApi(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri) {
		String endpoint = issuerUri + "/protocol/openid-connect";
		OAuthFlow flow = new OAuthFlow().authorizationUrl(endpoint + "/auth")
			.tokenUrl(endpoint + "/token")
			.scopes(new Scopes());
		SecurityScheme scheme = new SecurityScheme().type(SecurityScheme.Type.OAUTH2)
			.description("Authorization code flow with PKCE")
			.flows(new OAuthFlows().authorizationCode(flow));
		return new OpenAPI().components(new Components().addSecuritySchemes(SECURITY_SCHEME, scheme));
	}

	/** Documents the domain enums with their JSON values; springdoc would list the Java constant names. */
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
