package org.ipn.mx.among.bugs.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.entity.Player;
import org.ipn.mx.among.bugs.domain.entity.RefreshToken;
import org.ipn.mx.among.bugs.repository.auth.RefreshTokenRepository;
import org.ipn.mx.among.bugs.repository.player.PlayerRepository;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.ipn.mx.among.bugs.service.JwtService.COOKIE_NAME;
import static org.ipn.mx.among.bugs.service.JwtService.HEADER_STRING;
import static org.ipn.mx.among.bugs.service.JwtService.REFRESH_COOKIE_NAME;
import static org.ipn.mx.among.bugs.service.JwtService.TOKEN_PREFIX;

@Service
@RequiredArgsConstructor
public class AuthTokenService {

	public record TokenPair(String accessToken, String refreshToken) {
	}

	private final JwtService jwtService;
	private final RefreshTokenRepository refreshTokenRepository;
	private final PlayerRepository playerRepository;
	private final ObjectMapper objectMapper;

	@Transactional
	public TokenPair issuePlayerTokens(String playerId, String username, Collection<? extends GrantedAuthority> roles) {
		try {
			Claims claims = Jwts.claims()
					.add("newEmail", username)
					.add("roles", objectMapper.writeValueAsString(roles))
					.add(JwtService.TOKEN_TYPE_CLAIM, JwtService.TOKEN_TYPE_ACCESS)
					.build();
			String accessToken = jwtService.generateToken(claims, playerId);
			String refreshToken = createRefreshToken(Long.parseLong(playerId));
			return new TokenPair(accessToken, refreshToken);
		} catch (Exception e) {
			throw new IllegalStateException("Failed to issue auth tokens", e);
		}
	}

	@Transactional
	public TokenPair refresh(String refreshTokenJwt) {
		Claims claims = jwtService.extractAllClaims(refreshTokenJwt);
		if (!jwtService.isRefreshToken(claims)) {
			throw new JwtException("Invalid refresh token type");
		}

		String tokenId = claims.get(JwtService.JTI_CLAIM, String.class);
		if (tokenId == null || tokenId.isBlank()) {
			throw new JwtException("Missing refresh token id");
		}

		RefreshToken stored = refreshTokenRepository.findByTokenIdAndRevokedFalse(tokenId)
				.orElseThrow(() -> new JwtException("Refresh token revoked or unknown"));

		if (stored.getExpiryDate().isBefore(LocalDateTime.now())) {
			stored.setRevoked(true);
			refreshTokenRepository.save(stored);
			throw new JwtException("Refresh token expired");
		}

		stored.setRevoked(true);
		refreshTokenRepository.save(stored);

		Player player = stored.getPlayer();
		List<GrantedAuthority> roles = List.of(new SimpleGrantedAuthority("ROLE_PLAYER"));
		return issuePlayerTokens(player.getId().toString(), player.getUsername(), roles);
	}

	@Transactional
	public void revokeAllForPlayer(Long playerId) {
		refreshTokenRepository.revokeAllActiveForPlayer(playerId);
	}

	public void writeAuthResponse(HttpServletResponse response, TokenPair tokens) {
		response.addHeader(HEADER_STRING, TOKEN_PREFIX + tokens.accessToken());
		writeAuthCookies(response, tokens);
	}

	public void writeAuthCookies(HttpServletResponse response, TokenPair tokens) {
		Cookie accessCookie = new Cookie(COOKIE_NAME, tokens.accessToken());
		accessCookie.setHttpOnly(true);
		accessCookie.setPath("/");
		accessCookie.setMaxAge((int) (jwtService.getExpirationMs() / 1000));
		response.addCookie(accessCookie);

		Cookie refreshCookie = new Cookie(REFRESH_COOKIE_NAME, tokens.refreshToken());
		refreshCookie.setHttpOnly(true);
		refreshCookie.setPath("/");
		refreshCookie.setMaxAge((int) (jwtService.getRefreshExpirationMs() / 1000));
		response.addCookie(refreshCookie);
	}

	public void clearAuthCookies(HttpServletResponse response) {
		clearCookie(response, COOKIE_NAME);
		clearCookie(response, REFRESH_COOKIE_NAME);
	}

	private String createRefreshToken(Long playerId) {
		Player player = playerRepository.findById(playerId)
				.orElseThrow(() -> new IllegalArgumentException("Player not found"));

		String tokenId = UUID.randomUUID().toString();
		LocalDateTime expiry = LocalDateTime.ofInstant(
				new Date(System.currentTimeMillis() + jwtService.getRefreshExpirationMs()).toInstant(),
				ZoneId.systemDefault()
		);
		refreshTokenRepository.save(new RefreshToken(tokenId, player, expiry));
		return jwtService.generateRefreshToken(playerId.toString(), tokenId);
	}

	private void clearCookie(HttpServletResponse response, String name) {
		Cookie cookie = new Cookie(name, "");
		cookie.setHttpOnly(true);
		cookie.setPath("/");
		cookie.setMaxAge(0);
		response.addCookie(cookie);
	}

}
