package io.github.rcanbinici.orders.shared;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Creates RFC 9457 problems whose type is a URN of this service. */
public final class Problems {

	private static final String TYPE_PREFIX = "urn:olist-order-service:problem:";

	private Problems() {
	}

	public static ProblemDetail of(HttpStatus status, String name, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(type(name));
		problem.setTitle(title);
		return problem;
	}

	public static ProblemDetail unauthorized() {
		return of(HttpStatus.UNAUTHORIZED, "unauthorized", "Unauthorized", "The request needs a valid bearer token.");
	}

	public static ProblemDetail forbidden(String detail) {
		return of(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", detail);
	}

	/** For a caller whose role does not allow the request at all. */
	public static ProblemDetail forbidden() {
		return forbidden("The caller may not make this request.");
	}

	public static ProblemDetail malformedRequest(String detail) {
		return of(HttpStatus.BAD_REQUEST, "malformed-request", "Malformed request", detail);
	}

	/** For what Spring Security's firewall rejects. The rejected input is not repeated, because it may be an attack. */
	public static ProblemDetail rejectedRequest() {
		return malformedRequest("The request path, method or a header is not allowed");
	}

	public static URI type(String name) {
		return URI.create(TYPE_PREFIX + name);
	}

}
