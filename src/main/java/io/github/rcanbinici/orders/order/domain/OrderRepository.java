package io.github.rcanbinici.orders.order.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, String>, JpaSpecificationExecutor<Order> {

	/**
	 * Loads the order with its lines and what they refer to in one query. The payments are left to a second one:
	 * joining two collections would return every combination of a line and a payment.
	 */
	@Override
	@EntityGraph(attributePaths = { "lines.product.category", "lines.seller" })
	Optional<Order> findById(String id);

	/** The result has no entry for an order without lines. */
	@Query("""
			select new io.github.rcanbinici.orders.order.domain.OrderLineTotals(
				line.id.orderId, count(*), sum(line.price + line.freightValue))
			from OrderLine line
			where line.id.orderId in :orderIds
			group by line.id.orderId
			""")
	List<OrderLineTotals> findLineTotals(Collection<String> orderIds);

	Page<Order> findByCustomerIdOrderByPurchasedAtDesc(String customerId, Pageable pageable);

}
