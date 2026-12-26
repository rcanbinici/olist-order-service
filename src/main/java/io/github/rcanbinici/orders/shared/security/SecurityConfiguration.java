package io.github.rcanbinici.orders.shared.security;

import java.util.function.Supplier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper jsonMapper) {
		SecurityProblems problems = new SecurityProblems(jsonMapper);
		JwtAuthenticationConverter authenticationConverter = new JwtAuthenticationConverter();
		authenticationConverter.setJwtGrantedAuthoritiesConverter(new KeycloakRolesConverter());
		return http
			.authorizeHttpRequests(requests -> requests
				.requestMatchers("/actuator/health", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**")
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
