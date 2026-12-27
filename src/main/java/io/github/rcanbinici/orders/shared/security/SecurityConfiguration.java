package io.github.rcanbinici.orders.shared.security;

import java.util.function.Supplier;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.firewall.CompositeRequestRejectedHandler;
import org.springframework.security.web.firewall.ObservationMarkingRequestRejectedHandler;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * Decides which roles may call which endpoint. Which orders a caller may see or change is decided in the
 * application layer. The import profile has no web server, so it does not need any of this.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class SecurityConfiguration {

	private static final String CUSTOMER = "CUSTOMER";

	private static final String SELLER = "SELLER";

	private static final String ADMIN = "ADMIN";

	/**
	 * Spring Security also protects the management port. Prometheus has no token, so the endpoints are open there; what
	 * protects them is that the port is separate and by default only reachable from this machine. The matcher applies
	 * only to requests on the management port. On the main port the same paths reach the chain below, which denies them.
	 */
	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE)
	SecurityFilterChain managementSecurityFilterChain(HttpSecurity http) {
		return http.securityMatcher(EndpointRequest.toAnyEndpoint())
			.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.csrf(AbstractHttpConfigurer::disable)
			.build();
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper jsonMapper) {
		SecurityProblems problems = new SecurityProblems(jsonMapper);
		JwtAuthenticationConverter authenticationConverter = new JwtAuthenticationConverter();
		authenticationConverter.setJwtGrantedAuthoritiesConverter(new KeycloakRolesConverter());
		return http
			.authorizeHttpRequests(requests -> requests
				.requestMatchers("/livez", "/readyz", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**")
				.permitAll()
				.requestMatchers(HttpMethod.POST, "/api/orders")
				.access(roleWithItsClaim(CUSTOMER, ADMIN))
				.requestMatchers("/api/**")
				.access(roleWithItsClaim(CUSTOMER, SELLER, ADMIN))
				.anyRequest()
				.denyAll())
			.oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(authenticationConverter))
				.authenticationEntryPoint(problems)
				.accessDeniedHandler(problems))
			.exceptionHandling(handling -> handling.authenticationEntryPoint(problems).accessDeniedHandler(problems))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			// CSRF abuses credentials that a browser sends by itself. There are no cookies here: the client has to
			// add the token to every request, which another site cannot do.
			.csrf(AbstractHttpConfigurer::disable)
			.build();
	}

	/**
	 * Answers what the firewall rejects before the chains above, on both ports. The default handler forwards to /error,
	 * which the chain denies, so the client would get a 401. As in the default, the first handler marks the request in
	 * the metrics as rejected.
	 */
	@Bean
	RequestRejectedHandler requestRejectedHandler(JsonMapper jsonMapper,
			ObjectProvider<ObservationRegistry> observationRegistry) {
		return new CompositeRequestRejectedHandler(
				new ObservationMarkingRequestRejectedHandler(
						observationRegistry.getIfAvailable(() -> ObservationRegistry.NOOP)),
				new SecurityProblems(jsonMapper));
	}

	/**
	 * The service identifies a caller by the subject, so a token without one is invalid. Spring Boot adds this bean to
	 * its own checks of issuer, expiry and audience.
	 */
	@Bean
	OAuth2TokenValidator<Jwt> subjectValidator() {
		return new JwtClaimValidator<String>(JwtClaimNames.SUB, StringUtils::hasText);
	}

	private static AuthorizationManager<RequestAuthorizationContext> roleWithItsClaim(String... roles) {
		return AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAnyRole(roles),
				SecurityConfiguration::hasClaimsOfItsRoles);
	}

	/** A customer or seller token that does not say which customer or seller it belongs to is unusable. */
	private static AuthorizationResult hasClaimsOfItsRoles(Supplier<? extends Authentication> authentication,
			RequestAuthorizationContext context) {
		return new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken token
				&& (!hasRole(token, CUSTOMER) || hasClaim(token, TokenClaims.CUSTOMER_ID))
				&& (!hasRole(token, SELLER) || hasClaim(token, TokenClaims.SELLER_ID)));
	}

	private static boolean hasRole(JwtAuthenticationToken token, String role) {
		return token.getAuthorities().stream().anyMatch(authority -> ("ROLE_" + role).equals(authority.getAuthority()));
	}

	private static boolean hasClaim(JwtAuthenticationToken token, String claim) {
		return StringUtils.hasText(token.getToken().getClaimAsString(claim));
	}

}
