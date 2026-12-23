package io.github.rcanbinici.orders.order.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.github.rcanbinici.orders.order.application.CreateOrderCommand;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.shared.Address;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Without a delivery address, the order gets a copy of the customer's address. */
public record CreateOrderRequest(
		@NotNull @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String customerId,
		@Valid AddressRequest deliveryAddress,
		@NotNull @Size(min = 1, max = 50) List<@NotNull @Valid LineRequest> lines,
		@NotNull @Size(min = 1, max = 30) List<@NotNull @Valid PaymentRequest> payments) {

	/** Call only on a validated request. */
	CreateOrderCommand toCommand() {
		return new CreateOrderCommand(customerId, deliveryAddress == null ? null : deliveryAddress.toAddress(),
				lines.stream().map(LineRequest::toLine).toList(),
				payments.stream().map(PaymentRequest::toPayment).toList());
	}

	public record AddressRequest(
			@NotNull @Pattern(regexp = "^[0-9]{5}$", message = "must be 5 digits") String zipCodePrefix,
			// PostgreSQL cannot store the NUL character, and no city name contains a control character.
			@NotBlank @Size(max = 100) @Pattern(regexp = "^\\P{Cntrl}*$",
					message = "must not contain control characters") String city,
			@NotNull @Pattern(regexp = "^[A-Z]{2}$", message = "must be 2 upper-case letters") String state) {

		private Address toAddress() {
			return new Address(zipCodePrefix, city, state);
		}

	}

	public record LineRequest(
			@NotNull @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String productId,
			@NotNull @Pattern(regexp = OlistId.PATTERN, message = OlistId.MESSAGE) String sellerId,
			@NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal price,
			@NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal freightValue,
			@StorableInstant Instant shippingLimitAt) {

		private CreateOrderCommand.Line toLine() {
			return new CreateOrderCommand.Line(productId, sellerId, price, freightValue, shippingLimitAt);
		}

	}

	public record PaymentRequest(
			@NotNull @DefinedPaymentType PaymentType type,
			@NotNull @Min(1) Integer installments,
			@NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal amount) {

		private CreateOrderCommand.Payment toPayment() {
			return new CreateOrderCommand.Payment(type, installments, amount);
		}

	}

}
