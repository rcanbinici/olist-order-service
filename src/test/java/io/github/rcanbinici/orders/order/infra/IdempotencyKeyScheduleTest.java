package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

class IdempotencyKeyScheduleTest {

	private final IdempotencyKeyCleanup cleanup = mock();

	private final ApplicationContextRunner application = new ApplicationContextRunner()
		.withBean(IdempotencyKeyCleanup.class, () -> cleanup)
		.withUserConfiguration(IdempotencyConfiguration.class, IdempotencyKeySchedule.class);

	@Test
	void theCleanupRunsEvenIfTheOutboxRelayIsOff() {
		application.withPropertyValues("orders.outbox.relay.enabled=false").run(context -> {
			assertThat(context).hasSingleBean(IdempotencyKeySchedule.class);
			then(cleanup).should(timeout(5_000)).deleteExpiredKeys();
		});
	}

	@Test
	void theCleanupHasItsOwnSwitch() {
		application.withPropertyValues("orders.idempotency.cleanup.enabled=false")
			.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(IdempotencyKeySchedule.class));
	}

	@Test
	void theDelayComesFromTheProperties() {
		application.withPropertyValues("orders.idempotency.cleanup.delay=5m").run(context -> {
			ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
			context.getBean(IdempotencyKeySchedule.class).configureTasks(registrar);
			assertThat(registrar.getFixedDelayTaskList()).singleElement()
				.satisfies(task -> assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMinutes(5)));
		});
	}

	@ParameterizedTest
	@CsvSource({ "retention, 0s", "retention, 999ms", "cleanup.delay, 0s" })
	void theApplicationDoesNotStartWithLessThanASecond(String property, String value) {
		application.withPropertyValues("orders.idempotency." + property + "=" + value)
			.run(context -> assertThat(context).getFailure()
				.rootCause()
				.isInstanceOf(BindValidationException.class)
				.hasMessageContaining(property));
	}

}
