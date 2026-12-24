package io.github.rcanbinici.orders.order.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.shared.Address;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

/** Aggregate root: lines and payments are created and removed only through this class. */
@Entity
@Table(name = "orders")
public class Order {

	@Id
	private String id;

	@ManyToOne(fetch = FetchType.LAZY)
	private Customer customer;

	/** Olist's per-order customer_id; null for orders that do not come from the dataset. */
	private String sourceCustomerId;

	@Enumerated(EnumType.STRING)
	private OrderStatus status;

	private Instant purchasedAt;

	private Instant approvedAt;

	private Instant deliveredToCarrierAt;

	private Instant deliveredToCustomerAt;

	private Instant estimatedDeliveryAt;

	/** Snapshot taken at purchase time, so later changes to the customer do not affect it. */
	@Embedded
	@AttributeOverride(name = "zipCodePrefix", column = @Column(name = "delivery_zip_code_prefix"))
	@AttributeOverride(name = "city", column = @Column(name = "delivery_city"))
	@AttributeOverride(name = "state", column = @Column(name = "delivery_state"))
	private Address deliveryAddress;

	// Long, not long: ids are preassigned, so a null version is how Spring Data recognises a new order.
	@Version
	private Long version;

	@OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
	@OrderBy("id.lineNumber")
	private List<OrderLine> lines = new ArrayList<>();

	@OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
	@OrderBy("id.sequence")
	private List<Payment> payments = new ArrayList<>();

	// Hibernate inserts before it deletes, so reusing a removed line's number in one flush would break the
	// primary key. Remembering the highest number used prevents that.
	@Transient
	private int highestLineNumber;

	protected Order() {
	}

	public Order(String id, Customer customer, OrderStatus status, Instant purchasedAt, Address deliveryAddress) {
		this.id = id;
		this.customer = customer;
		this.status = status;
		this.purchasedAt = purchasedAt;
		this.deliveryAddress = deliveryAddress;
	}

	/** Adds a line with the next line number. */
	public OrderLine addLine(Product product, Seller seller, Instant shippingLimitAt, BigDecimal price,
			BigDecimal freightValue) {
		int highestPresent = lines.isEmpty() ? 0 : lines.getLast().getLineNumber();
		highestLineNumber = Math.max(highestLineNumber, highestPresent) + 1;
		OrderLine line = new OrderLine(this, highestLineNumber, product, seller, shippingLimitAt, price, freightValue);
		lines.add(line);
		return line;
	}

	/** Removes the line with this number, if present. The other lines keep their numbers. */
	public void removeLine(int lineNumber) {
		if (lines.removeIf(line -> line.getLineNumber() == lineNumber)) {
			highestLineNumber = Math.max(highestLineNumber, lineNumber);
		}
	}

	/** Adds a payment with the next sequence number. */
	public Payment addPayment(PaymentType type, int installments, BigDecimal amount) {
		int sequence = payments.isEmpty() ? 1 : payments.getLast().getSequence() + 1;
		Payment payment = new Payment(this, sequence, type, installments, amount);
		payments.add(payment);
		return payment;
	}

	/**
	 * Checks a status change without making it.
	 * @throws IllegalStatusTransitionException if the lifecycle does not allow the change
	 */
	public void requireChangeAllowed(OrderStatus newStatus) {
		if (!status.canChangeTo(newStatus)) {
			throw new IllegalStatusTransitionException(status, newStatus);
		}
	}

	/**
	 * Moves the order to the next status and records when it was approved, shipped or delivered.
	 * @throws IllegalStatusTransitionException if the lifecycle does not allow the change
	 */
	public void changeStatus(OrderStatus newStatus, Instant changedAt) {
		requireChangeAllowed(newStatus);
		this.status = newStatus;
		switch (newStatus) {
			case APPROVED -> this.approvedAt = changedAt;
			case SHIPPED -> this.deliveredToCarrierAt = changedAt;
			case DELIVERED -> this.deliveredToCustomerAt = changedAt;
			default -> {
				// The other statuses have no timestamp of their own.
			}
		}
	}

	public String getId() {
		return id;
	}

	public Customer getCustomer() {
		return customer;
	}

	public String getSourceCustomerId() {
		return sourceCustomerId;
	}

	public OrderStatus getStatus() {
		return status;
	}

	public Instant getPurchasedAt() {
		return purchasedAt;
	}

	public Instant getApprovedAt() {
		return approvedAt;
	}

	public Instant getDeliveredToCarrierAt() {
		return deliveredToCarrierAt;
	}

	public Instant getDeliveredToCustomerAt() {
		return deliveredToCustomerAt;
	}

	public Instant getEstimatedDeliveryAt() {
		return estimatedDeliveryAt;
	}

	public Address getDeliveryAddress() {
		return deliveryAddress;
	}

	public Long getVersion() {
		return version;
	}

	public List<OrderLine> getLines() {
		return Collections.unmodifiableList(lines);
	}

	public List<Payment> getPayments() {
		return Collections.unmodifiableList(payments);
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Order other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
