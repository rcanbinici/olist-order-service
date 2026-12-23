package io.github.rcanbinici.orders.order.domain;

import java.io.Serializable;

import jakarta.persistence.Embeddable;

@Embeddable
public record PaymentId(String orderId, int sequence) implements Serializable {
}
