package io.github.rcanbinici.orders.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;

import io.github.rcanbinici.orders.TestData;
import org.junit.jupiter.api.Test;

class OrderTest {

	private static final Instant CHANGED_AT = TestData.PURCHASED_AT.plusSeconds(3600);

	@Test
	void approvingSetsOnlyApprovedAt() {
		Order order = orderIn(OrderStatus.CREATED);

		order.changeStatus(OrderStatus.APPROVED, CHANGED_AT);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.APPROVED);
		assertTimestamps(order, CHANGED_AT, null, null);
	}

	@Test
	void shippingSetsOnlyDeliveredToCarrierAt() {
		Order order = orderIn(OrderStatus.PROCESSING);

		order.changeStatus(OrderStatus.SHIPPED, CHANGED_AT);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.SHIPPED);
		assertTimestamps(order, null, CHANGED_AT, null);
	}

	@Test
	void deliveringSetsOnlyDeliveredToCustomerAt() {
		Order order = orderIn(OrderStatus.SHIPPED);

		order.changeStatus(OrderStatus.DELIVERED, CHANGED_AT);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED);
		assertTimestamps(order, null, null, CHANGED_AT);
	}

	@Test
	void otherStatusesSetNoTimestamp() {
		Order order = orderIn(OrderStatus.APPROVED);

		order.changeStatus(OrderStatus.INVOICED, CHANGED_AT);
		order.changeStatus(OrderStatus.PROCESSING, CHANGED_AT);
		order.changeStatus(OrderStatus.CANCELED, CHANGED_AT);

		assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
		assertTimestamps(order, null, null, null);
	}

	@Test
	void anIllegalChangeThrowsAndChangesNothing() {
		Order order = orderIn(OrderStatus.CREATED);

		IllegalStatusTransitionException exception = catchThrowableOfType(IllegalStatusTransitionException.class,
				() -> order.changeStatus(OrderStatus.SHIPPED, CHANGED_AT));

		assertThat(exception.getCurrentStatus()).isEqualTo(OrderStatus.CREATED);
		assertThat(exception.getRequestedStatus()).isEqualTo(OrderStatus.SHIPPED);
		assertThat(exception.getAllowedStatuses()).containsExactly(OrderStatus.APPROVED, OrderStatus.CANCELED);
		assertThat(order.getStatus()).isEqualTo(OrderStatus.CREATED);
		assertTimestamps(order, null, null, null);
	}

	private static Order orderIn(OrderStatus status) {
		return new Order(OrderIds.newId(), TestData.customer(), status, TestData.PURCHASED_AT, TestData.ADDRESS);
	}

	private static void assertTimestamps(Order order, Instant approvedAt, Instant deliveredToCarrierAt,
			Instant deliveredToCustomerAt) {
		assertThat(order.getPurchasedAt()).isEqualTo(TestData.PURCHASED_AT);
		assertThat(order.getApprovedAt()).isEqualTo(approvedAt);
		assertThat(order.getDeliveredToCarrierAt()).isEqualTo(deliveredToCarrierAt);
		assertThat(order.getDeliveredToCustomerAt()).isEqualTo(deliveredToCustomerAt);
	}

}
