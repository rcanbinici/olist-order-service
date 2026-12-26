package io.github.rcanbinici.orders.order.infra;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes events from the outbox to Kafka, at least once and in order per order. An event is marked only after Kafka
 * has acknowledged it. If the application dies in between, the next run sends the whole batch again: consumers see
 * duplicates, such as the versions 0, 1, 0, 1 of an order, but lose nothing.
 */
@Component
class OutboxRelay {

	private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

	// Only a safety net: the producer gives up earlier, after its delivery.timeout.ms. If the relay gave up first, an
	// event could still be on its way while the next run sends it again.
	private static final Duration ACKNOWLEDGEMENT_TIMEOUT = Duration.ofSeconds(15);

	private final OutboxRepository outbox;

	private final KafkaTemplate<String, String> kafka;

	private final OutboxProperties properties;

	private final OutboxMetrics metrics;

	private final Clock clock;

	OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka, OutboxProperties properties,
			OutboxMetrics metrics, Clock clock) {
		this.outbox = outbox;
		this.kafka = kafka;
		this.properties = properties;
		this.metrics = metrics;
		this.clock = clock;
	}

	/**
	 * Publishes one batch. Does nothing while another instance is publishing, because two relays could change the order.
	 * @return false if an event could not be sent; it stays in the outbox for the next run
	 */
	@Transactional
	boolean publishBatch() {
		if (!outbox.tryLockForRelay()) {
			return true;
		}
		Timer.Sample run = Timer.start();
		List<OutboxEvent> events = outbox.findUnpublished(properties.relay().batchSize());
		List<Long> published = new ArrayList<>();
		boolean complete = send(events, published);
		outbox.markPublished(published, clock.instant());
		metrics.runFinished(run, published.size(), complete);
		return complete;
	}

	/**
	 * Sends the events and adds the acknowledged ids to the list, up to the first failure. Different orders are sent
	 * together, but an event waits until the previous one of the same order is acknowledged. Otherwise it could reach
	 * Kafka although the previous one failed.
	 */
	private boolean send(List<OutboxEvent> events, List<Long> published) {
		Map<OutboxEvent, CompletableFuture<?>> pending = new LinkedHashMap<>();
		Set<String> pendingOrders = new HashSet<>();
		for (OutboxEvent event : events) {
			if (!pendingOrders.add(event.aggregateId())) {
				if (!awaitAll(pending, published)) {
					return false;
				}
				pending.clear();
				pendingOrders.clear();
				pendingOrders.add(event.aggregateId());
			}
			CompletableFuture<?> acknowledgement = send(event);
			pending.put(event, acknowledgement);
			if (acknowledgement.isCompletedExceptionally()) {
				// Without Kafka every further send would also wait until it fails.
				break;
			}
		}
		return awaitAll(pending, published);
	}

	private CompletableFuture<?> send(OutboxEvent event) {
		ProducerRecord<String, String> record = new ProducerRecord<>(OutboxConfiguration.TOPIC, event.aggregateId(),
				event.payload());
		record.headers()
			.add("eventId", event.eventId().toString().getBytes(StandardCharsets.UTF_8))
			.add("eventType", event.eventType().getBytes(StandardCharsets.UTF_8));
		try {
			return kafka.send(record);
		}
		catch (KafkaException ex) {
			return CompletableFuture.failedFuture(ex);
		}
	}

	/** Waits in id order and stops at the first failure, even if later events were acknowledged. */
	private static boolean awaitAll(Map<OutboxEvent, CompletableFuture<?>> pending, List<Long> published) {
		for (Map.Entry<OutboxEvent, CompletableFuture<?>> entry : pending.entrySet()) {
			OutboxEvent event = entry.getKey();
			try {
				entry.getValue().get(ACKNOWLEDGEMENT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
				published.add(event.id());
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}
			catch (ExecutionException | TimeoutException ex) {
				log.warn("Could not publish event {} of order {}; it stays in the outbox and is sent again: {}",
						event.eventId(), event.aggregateId(), NestedExceptionUtils.getMostSpecificCause(ex).toString());
				return false;
			}
		}
		return true;
	}

}
