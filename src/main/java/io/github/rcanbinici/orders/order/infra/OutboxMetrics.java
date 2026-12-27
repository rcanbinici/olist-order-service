package io.github.rcanbinici.orders.order.infra;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/** Counts and times the work of the relay. All series exist from the start, so that the first event is visible too. */
@Component
class OutboxMetrics {

	private final Counter published;

	private final Counter sendFailures;

	private final Counter topicFailures;

	private final Timer emptyRuns;

	private final Timer publishedRuns;

	private final Timer failedRuns;

	private final MeterRegistry registry;

	OutboxMetrics(MeterRegistry registry) {
		this.registry = registry;
		published = Counter.builder("orders.outbox.published")
			.description("Events that Kafka acknowledged; an event that is sent twice counts twice")
			.register(registry);
		sendFailures = failures("send");
		topicFailures = failures("topic");
		emptyRuns = runs("empty");
		publishedRuns = runs("published");
		failedRuns = runs("failed");
	}

	/** A run stops at its first failure, so it has at most one. */
	void runFinished(Timer.Sample run, int publishedEvents, boolean complete) {
		published.increment(publishedEvents);
		if (!complete) {
			sendFailures.increment();
			run.stop(failedRuns);
		}
		else {
			run.stop(publishedEvents == 0 ? emptyRuns : publishedRuns);
		}
	}

	void topicCheckFailed() {
		topicFailures.increment();
	}

	private Counter failures(String stage) {
		return Counter.builder("orders.outbox.publish.failures")
			.description("Failed attempts to publish: sending an event, or checking the topic after an earlier failure")
			.tag("stage", stage)
			.register(registry);
	}

	/** Most runs find nothing to do. Without the tag they would hide how long the others take. */
	private Timer runs(String outcome) {
		return Timer.builder("orders.outbox.relay.run")
			.description("Duration of one run of the relay, without the commit")
			.tag("outcome", outcome)
			.register(registry);
	}

}
