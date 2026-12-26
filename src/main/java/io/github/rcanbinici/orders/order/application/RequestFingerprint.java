package io.github.rcanbinici.orders.order.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import tools.jackson.databind.json.JsonMapper;

/**
 * Identifies the content of a create request. It is computed from the parsed request, so white space, the order of the
 * JSON keys and the notation of a number or time do not matter.
 */
final class RequestFingerprint {

	// Not the mapper of the API: if a setting for the API changed the fingerprints, retries would be rejected.
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private RequestFingerprint() {
	}

	/** Returns the SHA-256 as 64 lowercase hex characters. */
	static String of(CreateOrderCommand command) {
		byte[] json = JSON.writeValueAsString(asStored(command)).getBytes(StandardCharsets.UTF_8);
		return HexFormat.of().formatHex(sha256().digest(json));
	}

	/** Amounts and times as the order stores them: 10 and 10.00 are the same price. */
	private static CreateOrderCommand asStored(CreateOrderCommand command) {
		return new CreateOrderCommand(command.customerId(), command.deliveryAddress(),
				command.lines()
					.stream()
					.map(line -> new CreateOrderCommand.Line(line.productId(), line.sellerId(),
							OrderService.money(line.price()), OrderService.money(line.freightValue()),
							OrderService.toDatabasePrecision(line.shippingLimitAt())))
					.toList(),
				command.payments()
					.stream()
					.map(payment -> new CreateOrderCommand.Payment(payment.type(), payment.installments(),
							OrderService.money(payment.amount())))
					.toList());
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Every Java platform must support SHA-256", ex);
		}
	}

}
