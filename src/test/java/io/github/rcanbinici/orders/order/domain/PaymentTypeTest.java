package io.github.rcanbinici.orders.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PaymentTypeTest {

	@ParameterizedTest
	@EnumSource
	void findsEveryTypeByItsStoredValue(PaymentType type) {
		assertThat(PaymentType.fromValue(type.getValue())).isEqualTo(type);
	}

	@Test
	void rejectsUnknownValues() {
		assertThatIllegalArgumentException().isThrownBy(() -> PaymentType.fromValue("cash"));
	}

}
