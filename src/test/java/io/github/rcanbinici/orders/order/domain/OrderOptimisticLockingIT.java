package io.github.rcanbinici.orders.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs without a surrounding test transaction, so every repository call commits in its own
 * transaction. The test therefore deletes its own data.
 */
@DataJpaTest
@Import(TestcontainersConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderOptimisticLockingIT {

	private final OrderRepository orders;

	private final CustomerRepository customers;

	private Customer customer;

	private Order order;

	@Autowired
	OrderOptimisticLockingIT(OrderRepository orders, CustomerRepository customers) {
		this.orders = orders;
		this.customers = customers;
	}

	@BeforeEach
	void saveOrder() {
		customer = customers.save(TestData.customer());
		order = orders.save(TestData.order(customer));
	}

	@AfterEach
	void deleteData() {
		orders.deleteById(order.getId());
		customers.deleteById(customer.getId());
	}

	@Test
	void secondOfTwoConcurrentChangesFails() {
		Order first = orders.findById(order.getId()).orElseThrow();
		Order second = orders.findById(order.getId()).orElseThrow();
		first.changeStatus(OrderStatus.APPROVED, TestData.PURCHASED_AT);
		second.changeStatus(OrderStatus.CANCELED, TestData.PURCHASED_AT);

		orders.save(first);

		assertThatThrownBy(() -> orders.save(second)).isInstanceOf(OptimisticLockingFailureException.class);
		assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.APPROVED);
	}

}
