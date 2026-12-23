package io.github.rcanbinici.orders.order.api;

import io.github.rcanbinici.orders.order.domain.OrderStatus;
import jakarta.validation.constraints.NotNull;

public record StatusChangeRequest(@NotNull OrderStatus status) {
}
