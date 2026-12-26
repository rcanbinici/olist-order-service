package io.github.rcanbinici.orders.order.application;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.networknt.schema.Error;
import io.github.rcanbinici.orders.EventSchemas;
import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The schemas must reject a wrong event, or a valid result would prove nothing. Each case changes one thing in a valid
 * event and expects exactly the error for it.
 */
class OrderEventSchemaTest {

	private static final int CREATED = 0;

	private static final int STATUS_CHANGED = 1;

	@Test
	void theUnchangedEventsAreValid() {
		assertThat(events()).hasSize(2).allSatisfy(EventSchemas::assertValid);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource
	void aWrongEventIsInvalid(String name, int event, Consumer<ObjectNode> mistake, String keyword) {
		ObjectNode json = (ObjectNode) JsonMapper.shared().readTree(events().get(event));
		mistake.accept(json);

		List<Error> errors = EventSchemas.validate(json.toString());

		assertThat(errors).singleElement().extracting(Error::getKeyword).isEqualTo(keyword);
	}

	// The wrong timestamps end with Z, so the pattern accepts them and only the format check can find the mistake.
	static Stream<Arguments> aWrongEventIsInvalid() {
		return Stream.of(
				mistake("total as a number", CREATED, event -> data(event).put("itemsTotal", 10.00), "type"),
				mistake("price as a number", CREATED,
						event -> ((ObjectNode) data(event).path("lines").path(0)).put("price", 10.00), "type"),
				mistake("money with one decimal", CREATED, event -> data(event).put("itemsTotal", "10.0"), "pattern"),
				mistake("missing envelope field", CREATED, event -> event.remove("orderVersion"), "required"),
				mistake("missing data field", CREATED, event -> data(event).remove("customerId"), "required"),
				mistake("missing nullable field", CREATED, event -> data(event).remove("estimatedDeliveryAt"),
						"required"),
				mistake("extra envelope field", CREATED, event -> event.put("extra", 1), "additionalProperties"),
				mistake("extra data field", CREATED, event -> data(event).put("extra", 1), "additionalProperties"),
				mistake("extra line field", CREATED,
						event -> ((ObjectNode) data(event).path("lines").path(0)).put("extra", 1),
						"additionalProperties"),
				mistake("invalid timestamp", CREATED, event -> event.put("occurredAt", "2026-13-45T10:00:00Z"),
						"format"),
				mistake("timestamp that is not UTC", CREATED,
						event -> event.put("occurredAt", "2026-01-15T12:00:00+03:00"), "pattern"),
				mistake("invalid eventId", CREATED, event -> event.put("eventId", "not-a-uuid"), "format"),
				mistake("change: missing field", STATUS_CHANGED, event -> data(event).remove("previousStatus"),
						"required"),
				mistake("change: extra field", STATUS_CHANGED, event -> data(event).put("extra", 1),
						"additionalProperties"),
				mistake("change: invalid timestamp", STATUS_CHANGED, event -> data(event).put("changedAt", "yesterdayZ"),
						"format"),
				mistake("change: invalid eventId", STATUS_CHANGED, event -> event.put("eventId", "not-a-uuid"),
						"format"),
				mistake("change: unknown status", STATUS_CHANGED, event -> data(event).put("newStatus", "SHIPPED"),
						"enum"));
	}

	private static Arguments mistake(String name, int event, Consumer<ObjectNode> mistake, String keyword) {
		return Arguments.of(name, event, mistake, keyword);
	}

	private static ObjectNode data(ObjectNode event) {
		return (ObjectNode) event.path("data");
	}

	/** An OrderCreated and an OrderStatusChanged, as the service writes them. */
	private static List<String> events() {
		List<String> payloads = new ArrayList<>();
		OrderEvents events = new OrderEvents(
				(eventId, aggregateId, eventType, payload, createdAt) -> payloads.add(payload));
		Order order = TestData.order(TestData.customer());
		order.addLine(TestData.product(TestData.category()), TestData.seller(), null, money("10.00"), money("2.50"));
		order.addPayment(PaymentType.VOUCHER, 1, money("12.50"));
		ReflectionTestUtils.setField(order, "version", 0L);
		events.created(order);
		order.changeStatus(OrderStatus.APPROVED, TestData.PURCHASED_AT);
		ReflectionTestUtils.setField(order, "version", 1L);
		events.statusChanged(order, OrderStatus.CREATED, TestData.PURCHASED_AT);
		return payloads;
	}

}
