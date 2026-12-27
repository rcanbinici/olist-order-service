package io.github.rcanbinici.orders.order.api;

import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import io.github.rcanbinici.orders.order.api.ApiExceptionHandler.InvalidField;
import io.github.rcanbinici.orders.order.application.DeliveryAddressRequiredException;
import io.github.rcanbinici.orders.order.application.IdempotencyKeyReusedException;
import io.github.rcanbinici.orders.order.application.OrderCreationNotPermittedException;
import io.github.rcanbinici.orders.order.application.OrderNotFoundException;
import io.github.rcanbinici.orders.order.application.PaymentTotalMismatchException;
import io.github.rcanbinici.orders.order.application.StatusChangeNotPermittedException;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException.UnknownReference;
import io.github.rcanbinici.orders.order.domain.IllegalStatusTransitionException;
import io.github.rcanbinici.orders.order.domain.OrderStatus;
import io.github.rcanbinici.orders.shared.Problems;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adds examples to the documented errors. They are made by the code that answers real errors, so they cannot differ from
 * it.
 */
@Component
class ProblemExamples implements OpenApiCustomizer {

	private static final String ORDER_ID = "54282e97f61c23b78330c15b154c867d";

	private static final String CUSTOMER_ID = "ff22e30958c13ffe219db7d711e8f564";

	private static final String PRODUCT_ID = "b98992ea80b467987a7fbb88e7f2076a";

	private final ApiExceptionHandler handler;

	private final JsonMapper jsonMapper;

	ProblemExamples(ApiExceptionHandler handler, JsonMapper jsonMapper) {
		this.handler = handler;
		this.jsonMapper = jsonMapper;
	}

	@Override
	public void customise(OpenAPI openApi) {
		openApi.getPaths()
			.values()
			.stream()
			.flatMap(path -> path.readOperations().stream())
			.forEach(operation -> problemsOf(operation).forEach(problem -> addExample(operation, problem)));
	}

	/** Every operation can also fail in the filter chain. The controller's answer of the same type says more, so it wins. */
	private List<ProblemDetail> problemsOf(Operation operation) {
		List<ProblemDetail> problems = new ArrayList<>(problemsOfController(operation.getOperationId()));
		for (ProblemDetail problem : List.of(Problems.unauthorized(), Problems.forbidden())) {
			if (problems.stream().noneMatch(other -> isSameKind(other, problem))) {
				problems.add(problem);
			}
		}
		return problems;
	}

	private static boolean isSameKind(ProblemDetail first, ProblemDetail second) {
		return first.getStatus() == second.getStatus() && first.getType().equals(second.getType());
	}

	private List<ProblemDetail> problemsOfController(String operationId) {
		return switch (operationId) {
			case "create" -> List.of(invalidField("lines[0].productId"),
					ApiExceptionHandler.unreadableBody("payments[0].type"),
					handler.handle(new OrderCreationNotPermittedException(CUSTOMER_ID)),
					handler.handle(new UnknownReferenceException(List.of(new UnknownReference("product", PRODUCT_ID)))),
					handler.handle(new PaymentTotalMismatchException(new BigDecimal("166.46"), new BigDecimal("145.00"))),
					handler.handle(new DeliveryAddressRequiredException(CUSTOMER_ID)),
					handler.handle(new IdempotencyKeyReusedException()));
			case "get" -> List.of(invalidField("id"), handler.handle(new OrderNotFoundException(ORDER_ID)));
			case "list" -> List.of(invalidField("customerId"), ApiExceptionHandler.invalidValue("status"));
			case "changeStatus" -> List.of(invalidField("id"), ApiExceptionHandler.unreadableBody("status"),
					handler.handle(new StatusChangeNotPermittedException(OrderStatus.CREATED, OrderStatus.APPROVED)),
					handler.handle(new OrderNotFoundException(ORDER_ID)),
					handler.handle(new IllegalStatusTransitionException(OrderStatus.APPROVED, OrderStatus.SHIPPED)),
					handler.handle(new OptimisticLockingFailureException("")));
			default -> throw new IllegalStateException(
					"Operation '%s' has no examples for its errors: add a case for it to ProblemExamples".formatted(operationId));
		};
	}

	private static ProblemDetail invalidField(String field) {
		return ApiExceptionHandler.validationFailed(List.of(new InvalidField(field, OlistId.MESSAGE)));
	}

	private void addExample(Operation operation, ProblemDetail problem) {
		String type = problem.getType().toString();
		// Converted here because springdoc has a mapper of its own, with other settings.
		Example example = new Example().value(jsonMapper.convertValue(problem, Object.class));
		documentedContent(operation, problem.getStatus()).addExamples(type.substring(type.lastIndexOf(':') + 1), example);
	}

	private static MediaType documentedContent(Operation operation, int status) {
		ApiResponse response = operation.getResponses().get(String.valueOf(status));
		Content content = response != null ? response.getContent() : null;
		MediaType problemJson = content != null ? content.get(APPLICATION_PROBLEM_JSON_VALUE) : null;
		if (problemJson == null) {
			throw new IllegalStateException("Operation '%s' has an example for status %d, but does not document %s for it"
				.formatted(operation.getOperationId(), status, APPLICATION_PROBLEM_JSON_VALUE));
		}
		return problemJson;
	}

}
