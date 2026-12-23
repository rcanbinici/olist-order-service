package io.github.rcanbinici.orders.order.domain;

import java.math.BigDecimal;
import java.time.Instant;

import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;

/** One line of an order. Created only through {@link Order#addLine}. */
@Entity
public class OrderLine {

	@EmbeddedId
	private OrderLineId id;

	@MapsId("orderId")
	@ManyToOne(fetch = FetchType.LAZY)
	private Order order;

	@ManyToOne(fetch = FetchType.LAZY)
	private Product product;

	@ManyToOne(fetch = FetchType.LAZY)
	private Seller seller;

	private Instant shippingLimitAt;

	private BigDecimal price;

	private BigDecimal freightValue;

	protected OrderLine() {
	}

	OrderLine(Order order, int lineNumber, Product product, Seller seller, Instant shippingLimitAt, BigDecimal price,
			BigDecimal freightValue) {
		this.id = new OrderLineId(order.getId(), lineNumber);
		this.order = order;
		this.product = product;
		this.seller = seller;
		this.shippingLimitAt = shippingLimitAt;
		this.price = price;
		this.freightValue = freightValue;
	}

	public OrderLineId getId() {
		return id;
	}

	public int getLineNumber() {
		return id.lineNumber();
	}

	public Order getOrder() {
		return order;
	}

	public Product getProduct() {
		return product;
	}

	public Seller getSeller() {
		return seller;
	}

	public Instant getShippingLimitAt() {
		return shippingLimitAt;
	}

	public BigDecimal getPrice() {
		return price;
	}

	public BigDecimal getFreightValue() {
		return freightValue;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof OrderLine other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
