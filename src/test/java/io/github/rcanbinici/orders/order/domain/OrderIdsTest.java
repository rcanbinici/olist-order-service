package io.github.rcanbinici.orders.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderIdsTest {

	@Test
	void newIdIs32LowercaseHexCharacters() {
		assertThat(OrderIds.newId()).matches("[0-9a-f]{32}");
	}

	@Test
	void newIdIsDifferentEachTime() {
		assertThat(OrderIds.newId()).isNotEqualTo(OrderIds.newId());
	}

}
