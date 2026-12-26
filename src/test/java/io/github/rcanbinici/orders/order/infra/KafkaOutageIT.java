package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import io.github.rcanbinici.orders.EventReader;
import io.github.rcanbinici.orders.TestData;
import io.github.rcanbinici.orders.TestcontainersConfiguration;
import io.github.rcanbinici.orders.customer.domain.Customer;
import io.github.rcanbinici.orders.customer.domain.CustomerRepository;
import io.github.rcanbinici.orders.order.application.Actor;
import io.github.rcanbinici.orders.order.application.CreateOrderCommand;
import io.github.rcanbinici.orders.order.application.OrderService;
import io.github.rcanbinici.orders.order.application.Role;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.order.domain.PaymentType;
import io.github.rcanbinici.orders.product.domain.Product;
import io.github.rcanbinici.orders.product.domain.ProductRepository;
import io.github.rcanbinici.orders.seller.domain.Seller;
import io.github.rcanbinici.orders.seller.domain.SellerRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** Pauses Kafka while the application and its relay are running, so no other test may use this context. */
@SpringBootTest(properties = "orders.outbox.relay.delay=200ms") // its own value also gives it its own containers
@ExtendWith(OutputCaptureExtension.class)
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class KafkaOutageIT {

	private static final Actor ADMIN = new Actor("admin", Set.of(Role.ADMIN), null, null);

	@Autowired
	private OrderService orderService;

	@Autowired
	private OutboxRepository outbox;

	@Autowired
	private CustomerRepository customers;

	@Autowired
	private ProductRepository products;

	@Autowired
	private SellerRepository sellers;

	@Autowired
	private KafkaContainer kafkaContainer;

	@Autowired
	private KafkaConnectionDetails kafka;

	@Autowired
	private HealthEndpoint health;

	@Autowired
	private MeterRegistry meters;

	@Test
	void ordersAreCreatedAndChangedWithoutKafkaAndTheirEventsArriveLater(CapturedOutput output) {
		CreateOrderCommand command = command();
		// The producer has a connection before the outage, as in a running system.
		String before = orderService.create(ADMIN, command).id();
		await().atMost(Duration.ofSeconds(20)).until(() -> outbox.findBacklog().events() == 0);

		List<String> during = new ArrayList<>();
		kafkaContainer.getDockerClient().pauseContainerCmd(kafkaContainer.getContainerId()).exec();
		try {
			Instant start = Instant.now();
			for (int i = 0; i < 3; i++) {
				String orderId = orderService.create(ADMIN, command).id();
				orderService.changeStatus(ADMIN, orderId, OrderStatus.APPROVED);
				orderService.changeStatus(ADMIN, orderId, OrderStatus.INVOICED);
				during.add(orderId);
			}
			// Less than one attempt to reach Kafka takes: no request waits for it.
			assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(4));

			await().atMost(Duration.ofSeconds(40)).until(() -> output.getOut().contains("it stays in the outbox"));
			assertThat(outbox.findBacklog().events()).isEqualTo(9);
			// The relay stops sending after the first failure, but the outage must still be visible.
			await().atMost(Duration.ofSeconds(30)).until(() -> failures("topic") >= 1);
			assertThat(failures("send")).isEqualTo(1);
			assertThat(health.healthForPath("readiness").getStatus()).isEqualTo(Status.UP);
		}
		finally {
			kafkaContainer.getDockerClient().unpauseContainerCmd(kafkaContainer.getContainerId()).exec();
		}

		await().atMost(Duration.ofSeconds(60)).until(() -> outbox.findBacklog().events() == 0);
		try (EventReader reader = new EventReader(kafka)) {
			assertThat(versions(reader.readOrder(before))).containsExactly(0L);
			for (String orderId : during) {
				// A send that seemed to fail may have arrived, so an event can be there twice. But the relay does not
				// send the next event before it, so unlike after a crash, the versions never go back.
				assertThat(versions(reader.readOrder(orderId))).isSorted().contains(0L, 1L, 2L);
			}
		}
	}

	private double failures(String stage) {
		return meters.get("orders.outbox.publish.failures").tag("stage", stage).counter().count();
	}

	private static List<Long> versions(List<ConsumerRecord<String, String>> records) {
		return records.stream()
			.map(record -> JsonMapper.shared()
				.readTree(record.value())
				.path("orderVersion")
				.asLong())
			.toList();
	}

	private CreateOrderCommand command() {
		Customer customer = customers.save(TestData.customer());
		Product product = products.save(TestData.product(null));
		Seller seller = sellers.save(TestData.seller());
		return new CreateOrderCommand(customer.getId(), null,
				List.of(new CreateOrderCommand.Line(product.getId(), seller.getId(), TestData.money("10.00"),
						TestData.money("2.50"), null)),
				List.of(new CreateOrderCommand.Payment(PaymentType.VOUCHER, 1, TestData.money("12.50"))));
	}

}
