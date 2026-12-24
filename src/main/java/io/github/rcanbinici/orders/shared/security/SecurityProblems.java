package io.github.rcanbinici.orders.shared.security;

import java.io.IOException;

import io.github.rcanbinici.orders.shared.Problems;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers 401 and 403 with an RFC 9457 problem. The filter chain rejects these requests before they reach a
 * controller, so no exception handler of Spring MVC sees them.
 */
class SecurityProblems implements AuthenticationEntryPoint, AccessDeniedHandler {

	// These set the status and the WWW-Authenticate header, but write no body.
	private final AuthenticationEntryPoint bearerEntryPoint = new BearerTokenAuthenticationEntryPoint();

	private final AccessDeniedHandler bearerAccessDeniedHandler = new BearerTokenAccessDeniedHandler();

	private final JacksonJsonHttpMessageConverter converter;

	SecurityProblems(JsonMapper jsonMapper) {
		this.converter = new JacksonJsonHttpMessageConverter(jsonMapper);
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
			throws IOException, ServletException {
		bearerEntryPoint.commence(request, response, ex);
		write(response, Problems.of(HttpStatus.UNAUTHORIZED, "unauthorized", "Unauthorized",
				"The request needs a valid bearer token."));
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
			throws IOException, ServletException {
		bearerAccessDeniedHandler.handle(request, response, ex);
		write(response, Problems.of(HttpStatus.FORBIDDEN, "forbidden", "Forbidden",
				"The caller may not make this request."));
	}

	private void write(HttpServletResponse response, ProblemDetail problem) throws IOException {
		try (ServletServerHttpResponse output = new ServletServerHttpResponse(response)) {
			converter.write(problem, MediaType.APPLICATION_PROBLEM_JSON, output);
		}
	}

}
