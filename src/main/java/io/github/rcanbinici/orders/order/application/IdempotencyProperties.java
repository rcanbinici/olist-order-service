package io.github.rcanbinici.orders.order.application;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the idempotency keys.
 *
 * @param retention how long a key is remembered; after that, a request with it creates a new order
 * @param cleanup how expired keys are deleted
 */
@Validated
@ConfigurationProperties("orders.idempotency")
public record IdempotencyProperties(@NotNull @DurationMin(seconds = 1) @DefaultValue("24h") Duration retention,
		@Valid @DefaultValue Cleanup cleanup) {

	/**
	 * @param enabled false switches off the scheduled cleanup; expired keys are still ignored
	 * @param delay pause between the end of one run and the start of the next
	 */
	public record Cleanup(@DefaultValue("true") boolean enabled,
			@NotNull @DurationMin(seconds = 1) @DefaultValue("1h") Duration delay) {
	}

}
