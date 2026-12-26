package io.github.rcanbinici.orders.order.infra;

import io.github.rcanbinici.orders.order.application.IdempotencyProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** Runs the cleanup of the idempotency keys. It has its own switch, so it does not depend on the outbox relay. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "orders.idempotency.cleanup.enabled", matchIfMissing = true)
class IdempotencyKeySchedule implements SchedulingConfigurer {

	private final IdempotencyKeyCleanup cleanup;

	private final IdempotencyProperties properties;

	IdempotencyKeySchedule(IdempotencyKeyCleanup cleanup, IdempotencyProperties properties) {
		this.cleanup = cleanup;
		this.properties = properties;
	}

	@Override
	public void configureTasks(ScheduledTaskRegistrar registrar) {
		registrar.addFixedDelayTask(cleanup::deleteExpiredKeys, properties.cleanup().delay());
	}

}
