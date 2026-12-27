package io.github.rcanbinici.orders.order.infra;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** Runs the relay and the cleanup. The delays count from the end of a run, so a run never overlaps with the next. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "orders.outbox.relay.enabled", matchIfMissing = true)
class OutboxSchedule implements SchedulingConfigurer {

	private static final Logger log = LoggerFactory.getLogger(OutboxSchedule.class);

	private static final Duration CLEANUP_DELAY = Duration.ofHours(1);

	private final OutboxRelay relay;

	private final OutboxCleanup cleanup;

	private final KafkaAdmin kafkaAdmin;

	private final OutboxProperties properties;

	private final OutboxMetrics metrics;

	// Only the scheduler uses it, and the runs of one task never overlap.
	private volatile boolean topicMayBeMissing;

	OutboxSchedule(OutboxRelay relay, OutboxCleanup cleanup, KafkaAdmin kafkaAdmin, OutboxProperties properties,
			OutboxMetrics metrics) {
		this.relay = relay;
		this.cleanup = cleanup;
		this.kafkaAdmin = kafkaAdmin;
		this.properties = properties;
		this.metrics = metrics;
	}

	@Override
	public void configureTasks(ScheduledTaskRegistrar registrar) {
		registrar.addFixedDelayTask(this::publish, properties.relay().delay());
		registrar.addFixedDelayTask(cleanup::deleteOldEvents, CLEANUP_DELAY);
	}

	/**
	 * Spring tries to create the topic only at startup. If Kafka was down then, or has lost its data since, the topic is
	 * missing, and every run would fail until a restart. So after a failure the topic is checked first.
	 */
	private void publish() {
		if (topicMayBeMissing && !topicExists()) {
			// During an outage only the first run gets as far as sending, so without this the failures would seem to stop.
			metrics.topicCheckFailed();
			return;
		}
		topicMayBeMissing = !relay.publishBatch();
	}

	private boolean topicExists() {
		try {
			return kafkaAdmin.initialize();
		}
		catch (IllegalStateException ex) {
			log.warn("Kafka is not available; events stay in the outbox until it is: {}", String.valueOf(ex.getCause()));
			return false;
		}
	}

}
