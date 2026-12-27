package io.github.rcanbinici.orders.shared.security;

import java.io.IOException;

import io.github.rcanbinici.orders.shared.Problems;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers 401, 403 and the 400 of the firewall with an RFC 9457 problem. Spring Security rejects these requests before
 * they reach a controller, so no exception handler of Spring MVC sees them.
 */
class SecurityProblems implements AuthenticationEntryPoint, AccessDeniedHandler, RequestRejectedHandler {

	private static final Logger log = LoggerFactory.getLogger(SecurityProblems.class);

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
		write(response, Problems.unauthorized());
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
			throws IOException, ServletException {
		bearerAccessDeniedHandler.handle(request, response, ex);
		write(response, Problems.forbidden());
	}

	// Only at debug level: anyone can send such requests, as many as they like. The message of the exception is left out,
	// because it repeats the rejected header, which can be a token or an attempt to forge log lines.
	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, RequestRejectedException ex)
			throws IOException {
		log.debug("The firewall rejected a request");
		ProblemDetail problem = Problems.rejectedRequest();
		response.setStatus(problem.getStatus());
		write(response, problem);
	}

	private void write(HttpServletResponse response, ProblemDetail problem) throws IOException {
		try (ServletServerHttpResponse output = new ServletServerHttpResponse(response)) {
			converter.write(problem, MediaType.APPLICATION_PROBLEM_JSON, output);
		}
	}

}
