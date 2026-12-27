package io.github.rcanbinici.orders.order.infra;

import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Refreshes the outbox gauges, also while the relay is switched off: that is when events pile up. The import profile has
 * no web server, so nobody could read them there.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnWebApplication
class OutboxBacklogSchedule implements SchedulingConfigurer {

	/** Shorter than the scrape interval of Prometheus (15 s), so that every scrape can see a new value. */
	private static final Duration DELAY = Duration.ofSeconds(10);

	private final OutboxBacklog backlog;

	OutboxBacklogSchedule(OutboxBacklog backlog) {
		this.backlog = backlog;
	}

	@Override
	public void configureTasks(ScheduledTaskRegistrar registrar) {
		registrar.addFixedDelayTask(backlog::refresh, DELAY);
	}

}
