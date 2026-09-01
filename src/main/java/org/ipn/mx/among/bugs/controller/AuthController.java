package org.ipn.mx.among.bugs.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.request.auth.RefreshTokenRequest;
import org.ipn.mx.among.bugs.domain.dto.request.player.CreatePlayerRequest;
import org.ipn.mx.among.bugs.domain.dto.response.auth.AuthResponse;
import org.ipn.mx.among.bugs.domain.dto.response.auth.RegisterResponse;
import org.ipn.mx.among.bugs.domain.dto.response.player.PlayerResponse;
import org.ipn.mx.among.bugs.service.AuthService;
import org.ipn.mx.among.bugs.service.AuthTokenService;
import org.ipn.mx.among.bugs.service.JwtService;
import org.ipn.mx.among.bugs.service.PlayerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

	private final AuthService service;
	private final PlayerService playerService;
	private final AuthTokenService authTokenService;

	@Value("${frontend.email.verification.url.success}")
	private String successUrl;
	@Value("${frontend.email.verification.url.error}")
	private String errorUrl;
	@Value("${frontend.email.verification.url.expired}")
	private String expiredUrl;

	@PostMapping("/register")
	public ResponseEntity<RegisterResponse> register(@RequestBody @Valid CreatePlayerRequest request) {
		RegisterResponse response = service.register(request);
		return ResponseEntity.ok(response);
	}

	@GetMapping("/verify")
	public ResponseEntity<Void> verifyAccount(@RequestParam("token") String token) {
		URI uri = switch (service.verifyAccount(token)) {
			case VALID -> URI.create(successUrl);
			case INVALID -> URI.create(errorUrl);
			case EXPIRED -> URI.create(expiredUrl);
		};
		return ResponseEntity.status(HttpStatus.FOUND)
				.location(uri)
				.build();
	}

	@GetMapping("/me")
	public ResponseEntity<PlayerResponse> me(@AuthenticationPrincipal Long playerId) {
		return ResponseEntity.ok(playerService.getPlayerProfile(playerId));
	}

	@PostMapping("/refresh")
	public ResponseEntity<AuthResponse> refresh(
			@CookieValue(value = JwtService.REFRESH_COOKIE_NAME, required = false) String cookieRefresh,
			@RequestBody(required = false) RefreshTokenRequest body,
			HttpServletResponse response
	) {
		String refreshToken = cookieRefresh;
		if ((refreshToken == null || refreshToken.isBlank()) && body != null) {
			refreshToken = body.refreshToken();
		}
		if (refreshToken == null || refreshToken.isBlank()) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
		}

		try {
			AuthTokenService.TokenPair tokens = authTokenService.refresh(refreshToken);
			authTokenService.writeAuthResponse(response, tokens);
			return ResponseEntity.ok(new AuthResponse(tokens.accessToken(), tokens.refreshToken()));
		} catch (Exception e) {
			authTokenService.clearAuthCookies(response);
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
		}
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void logout(
			@AuthenticationPrincipal Long playerId,
			HttpServletResponse response
	) {
		if (playerId != null && playerId > 0) {
			authTokenService.revokeAllForPlayer(playerId);
		}
		authTokenService.clearAuthCookies(response);
	}

}
