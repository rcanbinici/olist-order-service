package io.github.rcanbinici.replayer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderPlanTest {

	/** Times are hours after the purchase. The counts are the orders of this kind in the Olist data. */
	@ParameterizedTest(name = "{0}: approved {1}, shipped {2}, delivered {3}")
	@CsvSource(delimiter = '|', textBlock = """
			# The normal cases: every final status with all of its times
			created     |    |    |    | created@0
			approved    |  1 |    |    | created@0 approved@1
			invoiced    |  1 |    |    | created@0 approved@1 invoiced@1
			processing  |  1 |    |    | created@0 approved@1 invoiced@1 processing@1
			shipped     |  1 |  5 |    | created@0 approved@1 invoiced@5 processing@5 shipped@5
			delivered   |  1 |  5 |  9 | created@0 approved@1 invoiced@5 processing@5 shipped@5 delivered@9
			# 1,359 shipped before the approval
			delivered   |  5 |  3 |  9 | created@0 approved@5 invoiced@5 processing@5 shipped@5 delivered@9
			# 166 shipped before the purchase
			delivered   |  1 | -2 |  9 | created@0 approved@1 invoiced@1 processing@1 shipped@1 delivered@9
			# 23 delivered before they were shipped
			delivered   |  1 |  9 |  5 | created@0 approved@1 invoiced@9 processing@9 shipped@9 delivered@9
			# 61 delivered before the approval
			delivered   |  9 |  3 |  5 | created@0 approved@9 invoiced@9 processing@9 shipped@9 delivered@9
			# 14 delivered without an approval time
			delivered   |    |  5 |  9 | created@0 approved@0 invoiced@5 processing@5 shipped@5 delivered@9
			# 7 delivered without a delivery time
			delivered   |  1 |  5 |    | created@0 approved@1 invoiced@5 processing@5 shipped@5 delivered@5
			# 1 delivered without a carrier time
			delivered   |  1 |    |  9 | created@0 approved@1 invoiced@1 processing@1 shipped@1 delivered@9
			# 1 delivered without a carrier and a delivery time
			delivered   |  1 |    |    | created@0 approved@1 invoiced@1 processing@1 shipped@1 delivered@1
			# 141 canceled without any time after the purchase
			canceled    |    |    |    | created@0 canceled@0
			# 409 canceled after the approval
			canceled    |  1 |    |    | created@0 approved@1 canceled@1
			# 69 canceled after they were shipped
			canceled    |  1 |  5 |    | created@0 approved@1 invoiced@5 processing@5 shipped@5 canceled@5
			# 6 canceled with a delivery time: the lifecycle allows no cancellation after the delivery
			canceled    |  1 |  5 |  9 | created@0 approved@1 invoiced@5 processing@5 shipped@5 canceled@9
			# 609 unavailable after the approval, which is all of them
			unavailable |  1 |    |    | created@0 approved@1 unavailable@1
			# 0 unavailable without an approval time: the lifecycle still needs the approval
			unavailable |    |    |    | created@0 approved@0 unavailable@0
			# 0 unavailable with a carrier time: the lifecycle allows it only before the order is shipped
			unavailable |  1 |  5 |    | created@0 approved@1 invoiced@5 processing@5 unavailable@5
			""")
	void stepsFollowTheLifecycle(String status, Integer approved, Integer shipped, Integer delivered,
			String expected) {
		OrderPlan plan = OrderPlan
			.of(TestOrders.order("order", OrderStatus.fromValue(status), 0, approved, shipped, delivered));

		assertThat(plan.steps().stream().map(OrderPlanTest::text).collect(Collectors.joining(" "))).isEqualTo(expected);
		assertThat(plan.skipReason()).isNull();
		for (int i = 1; i < plan.steps().size(); i++) {
			assertThat(plan.steps().get(i - 1).status().canChangeTo(plan.steps().get(i).status())).isTrue();
		}
	}

	@Test
	void ordersTheApiCannotTakeAreSkipped() {
		// 775 orders in the data
		assertThat(skipReason(List.of(), List.of(TestOrders.payment("boleto")))).isEqualTo("no items");
		// 1 order
		assertThat(skipReason(TestOrders.lines(), List.of())).isEqualTo("no payments");
		// 3 orders, which have no items either
		assertThat(skipReason(TestOrders.lines(),
				List.of(TestOrders.payment("voucher"), TestOrders.payment("not_defined"))))
			.isEqualTo("payment type not_defined");
		for (String type : List.of("credit_card", "boleto", "voucher", "debit_card")) {
			assertThat(skipReason(TestOrders.lines(), List.of(TestOrders.payment(type)))).isNull();
		}
	}

	private static String skipReason(List<OlistOrder.Line> lines, List<OlistOrder.Payment> payments) {
		return OrderPlan.of(TestOrders.withContent(lines, payments)).skipReason();
	}

	private static String text(OrderPlan.Step step) {
		return step.status().getValue() + "@" + Duration.between(TestOrders.PURCHASED_AT, step.at()).toHours();
	}

}
