package org.ipn.mx.among.bugs.config.security;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.ipn.mx.among.bugs.service.JwtService;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;

import static org.ipn.mx.among.bugs.service.JwtService.COOKIE_NAME;
import static org.ipn.mx.among.bugs.service.JwtService.HEADER_STRING;
import static org.ipn.mx.among.bugs.service.JwtService.TOKEN_PREFIX;

public class JwtValidationFilter extends BasicAuthenticationFilter {

	private final JwtService jwtService;
	private final ObjectMapper objectMapper;

	public JwtValidationFilter(AuthenticationManager authenticationManager, ObjectMapper objectMapper, JwtService jwtService) {
		super(authenticationManager);
		this.objectMapper = objectMapper;
		this.jwtService = jwtService;
	}

	private static class SimpleGrantedAuthorityJsonCreator {
		@JsonCreator
		public SimpleGrantedAuthorityJsonCreator(@JsonProperty("authority") String role) {
		}
	}

	@Override
	protected void doFilterInternal(
			@NonNull HttpServletRequest request,
			@NonNull HttpServletResponse response,
			@NonNull FilterChain filterChain
	) throws ServletException, IOException {

		String jwt = resolveToken(request);

		if (jwt == null || jwt.isBlank() || jwt.chars().filter(ch -> ch == '.').count() != 2) {
			filterChain.doFilter(request, response);
			return;
		}

		try {
			Claims claims = jwtService.extractAllClaims(jwt);
			if (!jwtService.isAccessToken(claims)) {
				filterChain.doFilter(request, response);
				return;
			}
			final long playerId = Long.parseLong(claims.getSubject());
			Object authorities = claims.get("roles");
			Collection<? extends GrantedAuthority> roles = Arrays.asList(
					objectMapper
							.addMixIn(SimpleGrantedAuthority.class, SimpleGrantedAuthorityJsonCreator.class)
							.readValue(authorities.toString().getBytes(), SimpleGrantedAuthority[].class)
			);
			UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
					playerId, null, roles
			);
			SecurityContextHolder.getContext().setAuthentication(authToken);
		} catch (Exception ignored) {
		}

		filterChain.doFilter(request, response);
	}

	private String resolveToken(HttpServletRequest request) {
		final String authHeader = request.getHeader(HEADER_STRING);
		if (authHeader != null && authHeader.startsWith(TOKEN_PREFIX)) {
			return authHeader.substring(7);
		}

		if (request.getCookies() != null) {
			for (Cookie cookie : request.getCookies()) {
				if (COOKIE_NAME.equals(cookie.getName())) {
					return cookie.getValue();
				}
			}
		}
		return null;
	}
}
