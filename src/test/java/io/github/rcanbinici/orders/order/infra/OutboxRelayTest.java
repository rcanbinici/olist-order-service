package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

/** The order of sending and marking. The payload of each event is its id, so the sent payloads show the order. */
class OutboxRelayTest {

	private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

	private final OutboxRepository outbox = mock();

	private final KafkaTemplate<String, String> kafka = mock();

	private final MeterRegistry meters = new SimpleMeterRegistry();

	private final OutboxRelay relay = new OutboxRelay(outbox, kafka,
			new OutboxProperties(new OutboxProperties.Relay(true, Duration.ofMillis(500), 100), Duration.ofDays(7)),
			new OutboxMetrics(meters), Clock.fixed(NOW, ZoneOffset.UTC));

	private final List<String> sent = new ArrayList<>();

	/** The answer for some payloads; every other event is acknowledged at once. */
	private final Map<String, CompletableFuture<SendResult<String, String>>> answers = new HashMap<>();

	@BeforeEach
	void acknowledgeByDefault() {
		given(outbox.tryLockForRelay()).willReturn(true);
		given(kafka.send(anyRecord())).willAnswer(call -> {
			String payload = call.<ProducerRecord<String, String>>getArgument(0).value();
			sent.add(payload);
			return answers.getOrDefault(payload, acknowledged());
		});
	}

	@Test
	void everyAcknowledgedEventIsMarked() {
		stored(event(1, "a"), event(2, "b"), event(3, "a"));

		assertThat(relay.publishBatch()).isTrue();

		assertThat(sent).containsExactly("1", "2", "3");
		then(outbox).should().markPublished(List.of(1L, 2L, 3L), NOW);
		assertCounted(3, 0, "published");
	}

	@Test
	void nothingAfterAFailedEventIsMarkedEvenIfItWasAcknowledged() {
		stored(event(1, "a"), event(2, "b"), event(3, "c"));
		answers.put("2", failingLater());

		assertThat(relay.publishBatch()).isFalse();

		assertThat(sent).containsExactly("1", "2", "3");
		then(outbox).should().markPublished(List.of(1L), NOW);
		assertCounted(1, 1, "failed");
	}

	@Test
	void theNextEventOfAnOrderIsNotSentIfThePreviousOneFails() {
		stored(event(1, "a"), event(2, "b"), event(3, "b"), event(4, "c"));
		answers.put("2", failingLater());

		assertThat(relay.publishBatch()).isFalse();

		assertThat(sent).containsExactly("1", "2");
		then(outbox).should().markPublished(List.of(1L), NOW);
	}

	/** This is how the producer reports that it knows no broker, after waiting for max.block.ms. */
	@Test
	void afterAnImmediateFailureNothingElseIsSent() {
		stored(event(1, "a"), event(2, "b"), event(3, "c"));
		// Not given(kafka.send(...)): that would call the answer from the setup with null.
		willReturn(acknowledged()).willThrow(new KafkaException("down")).given(kafka).send(anyRecord());

		assertThat(relay.publishBatch()).isFalse();

		then(kafka).should(times(2)).send(anyRecord());
		then(outbox).should().markPublished(List.of(1L), NOW);
		assertCounted(1, 1, "failed");
	}

	@Test
	void anInstanceWithoutTheLockDoesNothing() {
		given(outbox.tryLockForRelay()).willReturn(false);

		assertThat(relay.publishBatch()).isTrue();

		then(outbox).should().tryLockForRelay();
		then(outbox).shouldHaveNoMoreInteractions();
		then(kafka).shouldHaveNoInteractions();
		assertCounted(0, 0, null);
	}

	@Test
	void aRunWithoutEventsIsTimedSeparately() {
		stored();

		assertThat(relay.publishBatch()).isTrue();

		assertCounted(0, 0, "empty");
	}

	/** Checks every counter of the relay. At most one run was timed, with this outcome. */
	private void assertCounted(int published, int failed, String outcome) {
		assertThat(meters.get("orders.outbox.published").counter().count()).isEqualTo(published);
		assertThat(failures("send")).isEqualTo(failed);
		assertThat(failures("topic")).isZero();
		assertThat(meters.get("orders.outbox.relay.run").timers()).hasSize(3)
			.allSatisfy(timer -> assertThat(timer.count())
				.isEqualTo(timer.getId().getTag("outcome").equals(outcome) ? 1 : 0));
	}

	private double failures(String stage) {
		return meters.get("orders.outbox.publish.failures").tag("stage", stage).counter().count();
	}

	private void stored(OutboxEvent... events) {
		given(outbox.findUnpublished(anyInt())).willReturn(List.of(events));
	}

	private static ProducerRecord<String, String> anyRecord() {
		return any();
	}

	private static OutboxEvent event(long id, String orderId) {
		return new OutboxEvent(id, UUID.randomUUID(), orderId, "OrderStatusChanged", String.valueOf(id));
	}

	private static CompletableFuture<SendResult<String, String>> acknowledged() {
		return CompletableFuture.completedFuture(null);
	}

	private static CompletableFuture<SendResult<String, String>> failingLater() {
		return new CompletableFuture<SendResult<String, String>>().completeAsync(() -> {
			throw new KafkaException("no acknowledgement");
		}, CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS));
	}

}
