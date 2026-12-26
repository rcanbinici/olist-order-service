package io.github.rcanbinici.orders.order.infra;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the outbox.
 *
 * @param relay how unpublished events are sent to Kafka
 * @param retention how long published events are kept
 */
@Validated
@ConfigurationProperties("orders.outbox")
record OutboxProperties(@Valid @DefaultValue Relay relay, @NotNull @DefaultValue("7d") Duration retention) {

	/**
	 * @param enabled false switches off the scheduled publishing and cleanup; events are still written
	 * @param delay pause between the end of one run and the start of the next
	 * @param batchSize events per run and transaction
	 */
	record Relay(@DefaultValue("true") boolean enabled, @NotNull @DefaultValue("500ms") Duration delay,
			@Min(1) @Max(10_000) @DefaultValue("100") int batchSize) {
	}

}
