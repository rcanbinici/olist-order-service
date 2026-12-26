package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.json.JsonMapper;

/** Validates events against the published JSON Schemas. */
public final class EventSchemas {

	// In draft 2020-12 "format" is only an annotation by default, so a wrong timestamp would be valid.
	private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
			builder -> builder.schemaRegistryConfig(
					SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));

	private static final Map<String, Schema> SCHEMAS = Map.of("OrderCreated", schema("order-created.v1"),
			"OrderStatusChanged", schema("order-status-changed.v1"));

	private EventSchemas() {
	}

	/** Takes the JSON text as consumers get it. */
	public static void assertValid(String json) {
		assertThat(validate(json)).as(json).isEmpty();
	}

	/** Picks the schema by the eventType and returns what is wrong with the event. */
	public static List<Error> validate(String json) {
		String eventType = JsonMapper.shared().readTree(json).path("eventType").asString();
		assertThat(SCHEMAS).containsKey(eventType);
		return SCHEMAS.get(eventType).validate(json, InputFormat.JSON);
	}

	private static Schema schema(String name) {
		return REGISTRY.getSchema(EventSchemas.class.getResourceAsStream("/events/" + name + ".schema.json"),
				InputFormat.JSON);
	}

}
