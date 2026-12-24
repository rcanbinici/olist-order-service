package io.github.rcanbinici.orders.order.api;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.rcanbinici.orders.order.application.Actor;
import io.github.rcanbinici.orders.order.application.Role;
import io.github.rcanbinici.orders.shared.security.TokenClaims;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Translates the validated token into an {@link Actor}, so the application layer does not know Spring Security. */
final class Actors {

	private Actors() {
	}

	static Actor from(JwtAuthenticationToken authentication) {
		Set<String> authorities = AuthorityUtils.authorityListToSet(authentication.getAuthorities());
		Set<Role> roles = Arrays.stream(Role.values())
			.filter(role -> authorities.contains("ROLE_" + role.name()))
			.collect(Collectors.toSet());
		Jwt jwt = authentication.getToken();
		return new Actor(jwt.getSubject(), roles, jwt.getClaimAsString(TokenClaims.CUSTOMER_ID),
				jwt.getClaimAsString(TokenClaims.SELLER_ID));
	}

}
