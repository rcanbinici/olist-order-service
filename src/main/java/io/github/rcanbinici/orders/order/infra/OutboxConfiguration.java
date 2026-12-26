package io.github.rcanbinici.orders.order.infra;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.support.ProducerListener;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxProperties.class)
class OutboxConfiguration {

	static final String TOPIC = "orders.events";

	/** Spring creates the topic at startup if it does not exist. One replica, because there is one broker. */
	@Bean
	NewTopic orderEventsTopic() {
		return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build();
	}

	/** The default listener logs an error with the content of every failed event; the relay logs one warning instead. */
	@Bean
	ProducerListener<Object, Object> silentProducerListener() {
		return new ProducerListener<>() {
		};
	}

	@Bean
	MeterBinder unpublishedEvents(OutboxRepository outbox) {
		return registry -> Gauge.builder("orders.outbox.unpublished", outbox, OutboxRepository::countUnpublished)
			.description("Events in the outbox that are not published yet")
			.register(registry);
	}

}
