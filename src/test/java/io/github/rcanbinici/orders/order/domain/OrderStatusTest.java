package io.github.rcanbinici.orders.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class OrderStatusTest {

	/** Every (from, to) pair, written out so that a mistake in the production table cannot hide here. */
	@ParameterizedTest(name = "{0} -> {1}: {2}")
	@CsvSource(textBlock = """
			CREATED, CREATED, false
			CREATED, APPROVED, true
			CREATED, INVOICED, false
			CREATED, PROCESSING, false
			CREATED, SHIPPED, false
			CREATED, DELIVERED, false
			CREATED, CANCELED, true
			CREATED, UNAVAILABLE, false

			APPROVED, CREATED, false
			APPROVED, APPROVED, false
			APPROVED, INVOICED, true
			APPROVED, PROCESSING, false
			APPROVED, SHIPPED, false
			APPROVED, DELIVERED, false
			APPROVED, CANCELED, true
			APPROVED, UNAVAILABLE, true

			INVOICED, CREATED, false
			INVOICED, APPROVED, false
			INVOICED, INVOICED, false
			INVOICED, PROCESSING, true
			INVOICED, SHIPPED, false
			INVOICED, DELIVERED, false
			INVOICED, CANCELED, true
			INVOICED, UNAVAILABLE, true

			PROCESSING, CREATED, false
			PROCESSING, APPROVED, false
			PROCESSING, INVOICED, false
			PROCESSING, PROCESSING, false
			PROCESSING, SHIPPED, true
			PROCESSING, DELIVERED, false
			PROCESSING, CANCELED, true
			PROCESSING, UNAVAILABLE, true

			SHIPPED, CREATED, false
			SHIPPED, APPROVED, false
			SHIPPED, INVOICED, false
			SHIPPED, PROCESSING, false
			SHIPPED, SHIPPED, false
			SHIPPED, DELIVERED, true
			SHIPPED, CANCELED, true
			SHIPPED, UNAVAILABLE, false

			DELIVERED, CREATED, false
			DELIVERED, APPROVED, false
			DELIVERED, INVOICED, false
			DELIVERED, PROCESSING, false
			DELIVERED, SHIPPED, false
			DELIVERED, DELIVERED, false
			DELIVERED, CANCELED, false
			DELIVERED, UNAVAILABLE, false

			CANCELED, CREATED, false
			CANCELED, APPROVED, false
			CANCELED, INVOICED, false
			CANCELED, PROCESSING, false
			CANCELED, SHIPPED, false
			CANCELED, DELIVERED, false
			CANCELED, CANCELED, false
			CANCELED, UNAVAILABLE, false

			UNAVAILABLE, CREATED, false
			UNAVAILABLE, APPROVED, false
			UNAVAILABLE, INVOICED, false
			UNAVAILABLE, PROCESSING, false
			UNAVAILABLE, SHIPPED, false
			UNAVAILABLE, DELIVERED, false
			UNAVAILABLE, CANCELED, false
			UNAVAILABLE, UNAVAILABLE, false
			""")
	void allowsOnlyTheTransitionsOfTheLifecycle(OrderStatus from, OrderStatus to, boolean allowed) {
		assertThat(from.canChangeTo(to)).isEqualTo(allowed);
		assertThat(from.allowedNext().contains(to)).isEqualTo(allowed);
	}

	@Test
	void listsTheNextStatusesInLifecycleOrder() {
		assertThat(OrderStatus.APPROVED.allowedNext()).containsExactly(OrderStatus.INVOICED, OrderStatus.CANCELED,
				OrderStatus.UNAVAILABLE);
	}

	@ParameterizedTest
	@EnumSource
	void findsEveryStatusByItsStoredValue(OrderStatus status) {
		assertThat(OrderStatus.fromValue(status.getValue())).isEqualTo(status);
	}

	@Test
	void rejectsUnknownValuesAndConstantNames() {
		assertThatIllegalArgumentException().isThrownBy(() -> OrderStatus.fromValue("lost"));
		assertThatIllegalArgumentException().isThrownBy(() -> OrderStatus.fromValue("SHIPPED"));
	}

}
