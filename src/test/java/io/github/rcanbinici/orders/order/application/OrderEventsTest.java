package io.github.rcanbinici.orders.order.application;

import static io.github.rcanbinici.orders.TestData.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.UUID;

import io.github.rcanbinici.orders.EventSchemas;
import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OrderEventsTest {

	private static final Instant CHANGED_AT = Instant.parse("2018-03-02T08:00:00.123456Z");

	private final Outbox outbox = mock();

	private final OrderEvents events = new OrderEvents(outbox);

	private final Seller seller = TestData.seller();

	private final Order order = TestData.order(TestData.customer());

	@Test
	void aNewOrderIsDescribedCompletely() {
		Product translated = TestData.product(TestData.category());
		Product untranslated = TestData.product(new Category("pc_gamer", null));
		// Amounts without decimals, with one and with two.
		order.addLine(translated, seller, CHANGED_AT, money("145"), money("21.4"));
		order.addLine(untranslated, seller, null, money("0.05"), money("0"));
		order.addLine(TestData.product(null), seller, null, money("1234567890.12"), money("1.00"));
		order.addPayment(PaymentType.CREDIT_CARD, 3, money("166.4"));
		setVersion(0);

		events.created(order);

		JsonNode event = storedEvent("OrderCreated", TestData.PURCHASED_AT);
		assertThat(event.path("occurredAt").asString()).isEqualTo("2018-03-01T10:15:30Z");
		assertThat(event.path("orderVersion").asLong()).isZero();
		assertThat(event.path("data")).isEqualTo(JsonMapper.shared().readTree("""
				{
				  "customerId": "%s",
				  "status": "created",
				  "purchasedAt": "2018-03-01T10:15:30Z",
				  "estimatedDeliveryAt": null,
				  "deliveryAddress": {"zipCodePrefix": "01310", "city": "sao paulo", "state": "SP"},
				  "lines": [
				    {"lineNumber": 1, "productId": "%s", "productCategory": "health_beauty", "sellerId": "%s",
				     "price": "145.00", "freightValue": "21.40", "shippingLimitAt": "2018-03-02T08:00:00.123456Z"},
				    {"lineNumber": 2, "productId": "%s", "productCategory": "pc_gamer", "sellerId": "%s",
				     "price": "0.05", "freightValue": "0.00", "shippingLimitAt": null},
				    {"lineNumber": 3, "productId": "%s", "productCategory": null, "sellerId": "%s",
				     "price": "1234567890.12", "freightValue": "1.00", "shippingLimitAt": null}
				  ],
				  "payments": [{"sequence": 1, "type": "credit_card", "installments": 3, "amount": "166.40"}],
				  "itemsTotal": "1234568035.17",
				  "freightTotal": "22.40",
				  "paymentsTotal": "166.40"
				}
				""".formatted(order.getCustomer().getId(), order.getLines().get(0).getProduct().getId(), seller.getId(),
				order.getLines().get(1).getProduct().getId(), seller.getId(),
				order.getLines().get(2).getProduct().getId(), seller.getId())));
	}

	@Test
	void aStatusChangeHasBothStatuses() {
		order.changeStatus(OrderStatus.APPROVED, CHANGED_AT);
		setVersion(7);

		events.statusChanged(order, OrderStatus.CREATED, CHANGED_AT);

		JsonNode event = storedEvent("OrderStatusChanged", CHANGED_AT);
		assertThat(event.path("occurredAt").asString()).isEqualTo("2018-03-02T08:00:00.123456Z");
		assertThat(event.path("orderVersion").asLong()).isEqualTo(7);
		assertThat(event.path("data")).isEqualTo(JsonMapper.shared().readTree("""
				{"previousStatus": "created", "newStatus": "approved", "changedAt": "2018-03-02T08:00:00.123456Z"}
				"""));
	}

	/** Checks what both event types have in common and returns the event. */
	private JsonNode storedEvent(String eventType, Instant createdAt) {
		ArgumentCaptor<UUID> eventId = ArgumentCaptor.captor();
		ArgumentCaptor<String> payload = ArgumentCaptor.captor();
		then(outbox).should()
			.append(eventId.capture(), eq(order.getId()), eq(eventType), payload.capture(), eq(createdAt));
		then(outbox).shouldHaveNoMoreInteractions();
		EventSchemas.assertValid(payload.getValue());

		JsonNode event = JsonMapper.shared().readTree(payload.getValue());
		assertThat(event.propertyNames()).containsExactly("eventId", "eventType", "schemaVersion", "occurredAt",
				"orderId", "orderVersion", "data");
		assertThat(event.path("eventId").asString()).isEqualTo(eventId.getValue().toString());
		assertThat(event.path("eventType").asString()).isEqualTo(eventType);
		assertThat(event.path("schemaVersion").asInt()).isEqualTo(1);
		assertThat(event.path("orderId").asString()).isEqualTo(order.getId());
		return event;
	}

	/** Only Hibernate sets the version. */
	private void setVersion(long version) {
		ReflectionTestUtils.setField(order, "version", version);
	}

}
