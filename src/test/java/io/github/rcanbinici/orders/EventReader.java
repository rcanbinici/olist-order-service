package io.github.rcanbinici.orders;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;

/** Reads the topic orders.events from the beginning, as a consumer without a group. */
public class EventReader implements AutoCloseable {

	private final KafkaConsumer<String, String> consumer;

	public EventReader(KafkaConnectionDetails kafka) {
		consumer = new KafkaConsumer<>(
				Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()),
				new StringDeserializer(), new StringDeserializer());
		consumer.assign(consumer.partitionsFor("orders.events")
			.stream()
			.map(partition -> new TopicPartition(partition.topic(), partition.partition()))
			.toList());
	}

	/** Every record that is in the topic now, in order per partition. */
	public List<ConsumerRecord<String, String>> readAll() {
		consumer.seekToBeginning(consumer.assignment());
		Map<TopicPartition, Long> end = consumer.endOffsets(consumer.assignment());
		List<ConsumerRecord<String, String>> records = new ArrayList<>();
		while (end.entrySet().stream().anyMatch(entry -> consumer.position(entry.getKey()) < entry.getValue())) {
			consumer.poll(Duration.ofMillis(200)).forEach(records::add);
		}
		return records;
	}

	/** Every record of one order. */
	public List<ConsumerRecord<String, String>> readOrder(String orderId) {
		return readAll().stream().filter(record -> orderId.equals(record.key())).toList();
	}

	/** Reads one order again and again until its records meet the condition. */
	public List<ConsumerRecord<String, String>> awaitOrder(String orderId, Duration timeout,
			Predicate<List<ConsumerRecord<String, String>>> condition) {
		return await().atMost(timeout).until(() -> readOrder(orderId), condition);
	}

	@Override
	public void close() {
		consumer.close();
	}

}
