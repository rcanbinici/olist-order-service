package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import java.time.Clock;
import java.time.Instant;

import io.github.rcanbinici.orders.order.infra.OutboxRepository.Backlog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

@ExtendWith(OutputCaptureExtension.class)
class OutboxBacklogTest {

	private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

	private final OutboxRepository outbox = mock();

	private final Clock clock = mock();

	private final MeterRegistry meters = new SimpleMeterRegistry();

	private final OutboxBacklog backlog = new OutboxBacklog(outbox, clock, meters);

	@BeforeEach
	void setClock() {
		given(clock.instant()).willReturn(NOW);
	}

	@Test
	void anEmptyOutboxHasNoAge() {
		given(outbox.findBacklog()).willReturn(new Backlog(0, null));

		backlog.refresh();

		assertGauges(0.0, 0.0);
	}

	@Test
	void theAgeIsThatOfTheOldestEvent() {
		given(outbox.findBacklog()).willReturn(new Backlog(3, NOW.minusMillis(90_500)));

		backlog.refresh();

		assertGauges(3.0, 90.5);
	}

	@Test
	void anEventFromAFasterClockHasNoNegativeAge() {
		given(outbox.findBacklog()).willReturn(new Backlog(1, NOW.plusSeconds(2)));

		backlog.refresh();

		assertGauges(1.0, 0.0);
	}

	@Test
	void readingTheGaugesDoesNotAskTheDatabase() {
		assertGauges(Double.NaN, Double.NaN);
		given(outbox.findBacklog()).willReturn(new Backlog(1, NOW));
		backlog.refresh();

		assertGauges(1.0, 0.0);
		assertGauges(1.0, 0.0);

		then(outbox).should(times(1)).findBacklog();
	}

	@Test
	void anErrorMakesTheValuesUnknownUntilTheDatabaseIsBack() {
		given(outbox.findBacklog()).willReturn(new Backlog(1, NOW))
			.willThrow(new DataAccessResourceFailureException("down"))
			.willReturn(new Backlog(2, NOW));

		backlog.refresh();
		backlog.refresh();
		assertGauges(Double.NaN, Double.NaN);

		backlog.refresh();
		assertGauges(2.0, 0.0);
	}

	@Test
	void errorsAreLoggedAtMostOncePerMinute(CapturedOutput output) {
		failAt(NOW, "first");
		failAt(NOW.plusSeconds(10), "second");
		failAt(NOW.plusSeconds(59), "third");
		failAt(NOW.plusSeconds(60), "fourth");

		assertThat(output).contains("first", "fourth").doesNotContain("second", "third");
	}

	private void failAt(Instant time, String message) {
		given(clock.instant()).willReturn(time);
		willThrow(new DataAccessResourceFailureException(message)).given(outbox).findBacklog();
		backlog.refresh();
	}

	private void assertGauges(Double unpublished, Double oldestAge) {
		assertThat(meters.get("orders.outbox.unpublished").gauge().value()).isEqualTo(unpublished);
		assertThat(meters.get("orders.outbox.oldest.age").gauge().value()).isEqualTo(oldestAge);
	}

}
