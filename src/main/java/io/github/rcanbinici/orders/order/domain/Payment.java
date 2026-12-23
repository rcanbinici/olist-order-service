package io.github.rcanbinici.orders.order.domain;

import java.math.BigDecimal;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;

/** One payment of an order. Created only through {@link Order#addPayment}. */
@Entity
public class Payment {

	@EmbeddedId
	private PaymentId id;

	@MapsId("orderId")
	@ManyToOne(fetch = FetchType.LAZY)
	private Order order;

	@Enumerated(EnumType.STRING)
	private PaymentType type;

	private int installments;

	private BigDecimal amount;

	protected Payment() {
	}

	Payment(Order order, int sequence, PaymentType type, int installments, BigDecimal amount) {
		this.id = new PaymentId(order.getId(), sequence);
		this.order = order;
		this.type = type;
		this.installments = installments;
		this.amount = amount;
	}

	public PaymentId getId() {
		return id;
	}

	public int getSequence() {
		return id.sequence();
	}

	public Order getOrder() {
		return order;
	}

	public PaymentType getType() {
		return type;
	}

	public int getInstallments() {
		return installments;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Payment other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
