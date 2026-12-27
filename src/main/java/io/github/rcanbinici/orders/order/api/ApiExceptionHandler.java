package io.github.rcanbinici.orders.order.api;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.rcanbinici.orders.order.application.DeliveryAddressRequiredException;
import io.github.rcanbinici.orders.order.application.IdempotencyKeyReusedException;
import io.github.rcanbinici.orders.order.application.OrderCreationNotPermittedException;
import io.github.rcanbinici.orders.order.application.OrderNotFoundException;
import io.github.rcanbinici.orders.order.application.PaymentTotalMismatchException;
import io.github.rcanbinici.orders.order.application.StatusChangeNotPermittedException;
import io.github.rcanbinici.orders.order.application.UnknownReferenceException;
import io.github.rcanbinici.orders.order.domain.IllegalStatusTransitionException;
import io.github.rcanbinici.orders.shared.Problems;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.MethodParameter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;

/** Answers every error with an RFC 9457 problem whose type is a URN of this service. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	private static final URI BLANK_TYPE = URI.create("about:blank");

	@ExceptionHandler
	ProblemDetail handle(OrderNotFoundException ex) {
		return Problems.of(HttpStatus.NOT_FOUND, "order-not-found", "Order not found", ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(IllegalStatusTransitionException ex) {
		ProblemDetail problem = Problems.of(HttpStatus.CONFLICT, "illegal-status-transition", "Illegal status transition",
				ex.getMessage());
		problem.setProperty("currentStatus", ex.getCurrentStatus());
		problem.setProperty("requestedStatus", ex.getRequestedStatus());
		problem.setProperty("allowedStatuses", ex.getAllowedStatuses());
		return problem;
	}

	@ExceptionHandler
	ProblemDetail handle(OptimisticLockingFailureException ex) {
		return Problems.of(HttpStatus.CONFLICT, "concurrent-modification", "Concurrent modification",
				"Another request changed the order at the same time. Read it again before retrying.");
	}

	@ExceptionHandler
	ProblemDetail handle(UnknownReferenceException ex) {
		ProblemDetail problem = Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "unknown-reference", "Unknown reference",
				ex.getMessage());
		problem.setProperty("unknownReferences", ex.getUnknownReferences());
		return problem;
	}

	@ExceptionHandler
	ProblemDetail handle(PaymentTotalMismatchException ex) {
		ProblemDetail problem = Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "payment-total-mismatch",
				"Payment total mismatch", ex.getMessage());
		problem.setProperty("orderTotal", ex.getOrderTotal());
		problem.setProperty("paymentsTotal", ex.getPaymentsTotal());
		return problem;
	}

	@ExceptionHandler
	ProblemDetail handle(DeliveryAddressRequiredException ex) {
		return Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "delivery-address-required", "Delivery address required",
				ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(IdempotencyKeyReusedException ex) {
		return Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency-key-reused", "Idempotency key reused",
				ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(OrderCreationNotPermittedException ex) {
		return Problems.forbidden(ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(StatusChangeNotPermittedException ex) {
		ProblemDetail problem = Problems.of(HttpStatus.FORBIDDEN, "status-change-not-permitted",
				"Status change not permitted", ex.getMessage());
		problem.setProperty("currentStatus", ex.getCurrentStatus());
		problem.setProperty("requestedStatus", ex.getRequestedStatus());
		return problem;
	}

	@ExceptionHandler
	ProblemDetail handle(InvalidParameterException ex) {
		return invalidParameter(ex.getMessage());
	}

	// Spring Security checks a header only when it is read. If a controller reads it, the exception for control
	// characters arrives here; everything else that the firewall rejects never gets to Spring MVC.
	@ExceptionHandler
	ProblemDetail handle(RequestRejectedException ex) {
		return Problems.rejectedRequest();
	}

	// Without this, the handler below would answer 500. Thrown again, they reach Spring Security's filter, which
	// answers 401 or 403. Spring MVC logs nothing when a handler throws the exception it was given.
	@ExceptionHandler({ AccessDeniedException.class, AuthenticationException.class })
	void leaveToSpringSecurity(RuntimeException ex) {
		throw ex;
	}

	// The cause is logged but not sent: it can reveal internals.
	@ExceptionHandler
	ProblemDetail handleUnexpected(Exception ex) {
		log.error("Unexpected error", ex);
		return Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal error",
				"The request could not be processed.");
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return validationFailed(ex, toInvalidFields(ex.getFieldErrors()), headers, status, request);
	}

	// Spring throws this one instead when a path or query parameter or a header of the same method has a constraint.
	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<InvalidField> errors = new ArrayList<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			if (result instanceof ParameterErrors bodyErrors) {
				errors.addAll(toInvalidFields(bodyErrors.getFieldErrors()));
			}
			else {
				String parameter = nameInRequest(result.getMethodParameter());
				result.getResolvableErrors()
					.forEach(error -> errors.add(new InvalidField(parameter, error.getDefaultMessage())));
			}
		}
		return validationFailed(ex, errors, headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		String parameter = ex instanceof MethodArgumentTypeMismatchException mismatch ? mismatch.getName()
				: ex.getPropertyName();
		return handleExceptionInternal(ex, invalidValue(parameter), headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		String field = ex.getCause() instanceof JacksonException cause ? fieldPath(cause) : "";
		return handleExceptionInternal(ex, unreadableBody(field), headers, status, request);
	}

	/** Gives the errors Spring describes itself, such as 405 or 415, a type named after their status. */
	@Override
	protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode statusCode,
			WebRequest request) {
		if (body instanceof ProblemDetail problem && (problem.getType() == null || problem.getType().equals(BLANK_TYPE))
				&& statusCode instanceof HttpStatus status) {
			problem.setType(Problems.type(status.name().toLowerCase(Locale.ROOT).replace('_', '-')));
		}
		return super.createResponseEntity(body, headers, statusCode, request);
	}

	private ResponseEntity<Object> validationFailed(Exception ex, List<InvalidField> errors, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		return handleExceptionInternal(ex, validationFailed(errors), headers, status, request);
	}

	static ProblemDetail validationFailed(List<InvalidField> errors) {
		ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "validation-failed", "Validation failed",
				"The request has invalid fields.");
		// Validators report in no fixed order.
		problem.setProperty("errors",
				errors.stream()
					.sorted(Comparator.comparing(InvalidField::field).thenComparing(InvalidField::message))
					.toList());
		return problem;
	}

	/** The field is empty if the body as a whole cannot be read. */
	static ProblemDetail unreadableBody(String field) {
		return Problems.malformedRequest(field.isEmpty() ? "The request body is missing or is not valid JSON"
				: "The request body has an invalid value at '%s'".formatted(field));
	}

	static ProblemDetail invalidValue(String parameter) {
		return invalidParameter("Parameter '%s' has an invalid value".formatted(parameter));
	}

	/** The caller knows a header by its own name, not by the name of the Java parameter. */
	private static String nameInRequest(MethodParameter parameter) {
		RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
		return header != null ? header.name() : parameter.getParameterName();
	}

	private static List<InvalidField> toInvalidFields(List<FieldError> errors) {
		return errors.stream().map(error -> new InvalidField(error.getField(), error.getDefaultMessage())).toList();
	}

	private static String fieldPath(JacksonException ex) {
		StringBuilder path = new StringBuilder();
		for (JacksonException.Reference reference : ex.getPath()) {
			if (reference.getPropertyName() == null) {
				path.append('[').append(reference.getIndex()).append(']');
			}
			else {
				path.append(path.isEmpty() ? "" : ".").append(reference.getPropertyName());
			}
		}
		return path.toString();
	}

	private static ProblemDetail invalidParameter(String detail) {
		return Problems.of(HttpStatus.BAD_REQUEST, "invalid-parameter", "Invalid parameter", detail);
	}

	record InvalidField(String field, String message) {
	}

}
