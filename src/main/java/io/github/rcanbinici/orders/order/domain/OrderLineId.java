package io.github.rcanbinici.orders.order.domain;

import java.io.Serializable;

import jakarta.persistence.Embeddable;

@Embeddable
public record OrderLineId(String orderId, int lineNumber) implements Serializable {
}
