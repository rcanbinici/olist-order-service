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

	public static URI type(String name) {
		return URI.create(TYPE_PREFIX + name);
	}

}
