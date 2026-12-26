package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** The scheduled runs of the relay, called one by one. */
class OutboxScheduleTest {

	private final OutboxRelay relay = mock();

	private final KafkaAdmin kafkaAdmin = mock();

	private final MeterRegistry meters = new SimpleMeterRegistry();

	private IntervalTask publishing;

	@BeforeEach
	void configureTasks() {
		ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
		OutboxProperties properties = new OutboxProperties(
				new OutboxProperties.Relay(true, Duration.ofMillis(300), 100), Duration.ofDays(7));
		new OutboxSchedule(relay, mock(), kafkaAdmin, properties, new OutboxMetrics(meters)).configureTasks(registrar);
		publishing = registrar.getFixedDelayTaskList().getFirst();
	}

	@Test
	void theDelayComesFromTheProperties() {
		assertThat(publishing.getIntervalDuration()).isEqualTo(Duration.ofMillis(300));
	}

	@Test
	void theTopicIsNotCheckedWhileEverythingWorks() {
		given(relay.publishBatch()).willReturn(true);

		run(3);

		then(relay).should(times(3)).publishBatch();
		then(kafkaAdmin).should(never()).initialize();
		assertThat(failedTopicChecks()).isZero();
	}

	@Test
	void afterAFailureNothingIsPublishedUntilTheTopicExists() {
		given(relay.publishBatch()).willReturn(false, true);
		given(kafkaAdmin.initialize()).willThrow(new IllegalStateException("Could not configure topics"))
			.willReturn(true);

		run(1);
		then(kafkaAdmin).should(never()).initialize();

		run(1);
		then(relay).should(times(1)).publishBatch();
		assertThat(failedTopicChecks()).isEqualTo(1);

		run(1);
		then(relay).should(times(2)).publishBatch();

		run(1);
		then(relay).should(times(3)).publishBatch();
		then(kafkaAdmin).should(times(2)).initialize();
		assertThat(failedTopicChecks()).isEqualTo(1);
	}

	private double failedTopicChecks() {
		return meters.get("orders.outbox.publish.failures").tag("stage", "topic").counter().count();
	}

	private void run(int times) {
		for (int i = 0; i < times; i++) {
			publishing.getRunnable().run();
		}
	}

}
