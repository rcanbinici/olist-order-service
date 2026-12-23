package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;

/** Thrown when the payments of a new order do not add up to its lines. */
public class PaymentTotalMismatchException extends RuntimeException {

	private final BigDecimal orderTotal;

	private final BigDecimal paymentsTotal;

	public PaymentTotalMismatchException(BigDecimal orderTotal, BigDecimal paymentsTotal) {
		super("The payments add up to %s, but the lines cost %s including freight".formatted(
				paymentsTotal.toPlainString(), orderTotal.toPlainString()));
		this.orderTotal = orderTotal;
		this.paymentsTotal = paymentsTotal;
	}

	public BigDecimal getOrderTotal() {
		return orderTotal;
	}

	public BigDecimal getPaymentsTotal() {
		return paymentsTotal;
	}

}
