package io.github.rcanbinici.orders.order.application;

import io.github.rcanbinici.orders.order.domain.OrderRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads order details through a cache. It does not know who is asking, so the caller must check that they may see the
 * order. This is a class of its own because Spring applies {@link Cacheable} only to calls from another bean.
 */
@Service
public class OrderDetailReader {

	public static final String CACHE = "orderDetails";

	private final OrderRepository orders;

	public OrderDetailReader(OrderRepository orders) {
		this.orders = orders;
	}

	/** @throws OrderNotFoundException if there is no such order; this answer is not cached */
	@Cacheable(CACHE)
	@Transactional(readOnly = true)
	public OrderDetail read(String orderId) {
		return orders.findById(orderId).map(OrderDetail::from).orElseThrow(() -> new OrderNotFoundException(orderId));
	}

}
