package io.github.rcanbinici.orders.order.application;

import java.time.Instant;
import java.util.List;

import io.github.rcanbinici.orders.order.domain.Order;
import io.github.rcanbinici.orders.order.domain.OrderLine;
import io.github.rcanbinici.orders.order.domain.Payment;
import io.github.rcanbinici.orders.product.domain.Category;
import io.github.rcanbinici.orders.shared.Address;

/** The complete new order. Amounts are strings, because many JSON readers turn numbers into floating point. */
record OrderCreated(String customerId, String status, Instant purchasedAt, Instant estimatedDeliveryAt,
		DeliveryAddress deliveryAddress, List<Line> lines, List<OrderPayment> payments, String itemsTotal,
		String freightTotal, String paymentsTotal) implements OrderEvent.Data {

	static final String EVENT_TYPE = "OrderCreated";

	static OrderCreated from(Order order) {
		return new OrderCreated(order.getCustomer().getId(), order.getStatus().getValue(), order.getPurchasedAt(),
				order.getEstimatedDeliveryAt(), DeliveryAddress.from(order.getDeliveryAddress()),
				order.getLines().stream().map(Line::from).toList(),
				order.getPayments().stream().map(OrderPayment::from).toList(),
				Money.toText(Money.sum(order.getLines(), OrderLine::getPrice)),
				Money.toText(Money.sum(order.getLines(), OrderLine::getFreightValue)),
				Money.toText(Money.sum(order.getPayments(), Payment::getAmount)));
	}

	record DeliveryAddress(String zipCodePrefix, String city, String state) {

		private static DeliveryAddress from(Address address) {
			return new DeliveryAddress(address.zipCodePrefix(), address.city(), address.state());
		}

	}

	/** The product category is the English name if there is one, else the Portuguese name, else null. */
	record Line(int lineNumber, String productId, String productCategory, String sellerId, String price,
			String freightValue, Instant shippingLimitAt) {

		private static Line from(OrderLine line) {
			return new Line(line.getLineNumber(), line.getProduct().getId(),
					categoryName(line.getProduct().getCategory()), line.getSeller().getId(),
					Money.toText(line.getPrice()), Money.toText(line.getFreightValue()), line.getShippingLimitAt());
		}

		private static String categoryName(Category category) {
			if (category == null) {
				return null;
			}
			return category.getNameEn() != null ? category.getNameEn() : category.getName();
		}

	}

	record OrderPayment(int sequence, String type, int installments, String amount) {

		private static OrderPayment from(Payment payment) {
			return new OrderPayment(payment.getSequence(), payment.getType().getValue(), payment.getInstallments(),
					Money.toText(payment.getAmount()));
		}

	}

}
