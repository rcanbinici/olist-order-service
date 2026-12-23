package io.github.rcanbinici.orders.order.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderLine;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.Payment;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.shared.Address;

public record OrderDetail(String id, String customerId, OrderStatus status, Instant purchasedAt, Instant approvedAt,
		Instant deliveredToCarrierAt, Instant deliveredToCustomerAt, Instant estimatedDeliveryAt,
		DeliveryAddress deliveryAddress, List<Line> lines, List<OrderPayment> payments, BigDecimal itemsTotal,
		BigDecimal freightTotal, BigDecimal paymentsTotal) {

	public static OrderDetail from(Order order) {
		return new OrderDetail(order.getId(), order.getCustomer().getId(), order.getStatus(), order.getPurchasedAt(),
				order.getApprovedAt(), order.getDeliveredToCarrierAt(), order.getDeliveredToCustomerAt(),
				order.getEstimatedDeliveryAt(), DeliveryAddress.from(order.getDeliveryAddress()),
				order.getLines().stream().map(Line::from).toList(),
				order.getPayments().stream().map(OrderPayment::from).toList(),
				Money.sum(order.getLines(), OrderLine::getPrice), Money.sum(order.getLines(), OrderLine::getFreightValue),
				Money.sum(order.getPayments(), Payment::getAmount));
	}

	public record DeliveryAddress(String zipCodePrefix, String city, String state) {

		static DeliveryAddress from(Address address) {
			return new DeliveryAddress(address.zipCodePrefix(), address.city(), address.state());
		}

	}

	/** The product category is the English name if there is one, else the Portuguese name, else null. */
	public record Line(int lineNumber, String productId, String productCategory, String sellerId, BigDecimal price,
			BigDecimal freightValue, Instant shippingLimitAt) {

		static Line from(OrderLine line) {
			return new Line(line.getLineNumber(), line.getProduct().getId(),
					categoryName(line.getProduct().getCategory()), line.getSeller().getId(), line.getPrice(),
					line.getFreightValue(), line.getShippingLimitAt());
		}

		private static String categoryName(Category category) {
			if (category == null) {
				return null;
			}
			return category.getNameEn() != null ? category.getNameEn() : category.getName();
		}

	}

	public record OrderPayment(int sequence, PaymentType type, int installments, BigDecimal amount) {

		static OrderPayment from(Payment payment) {
			return new OrderPayment(payment.getSequence(), payment.getType(), payment.getInstallments(),
					payment.getAmount());
		}

	}

}
