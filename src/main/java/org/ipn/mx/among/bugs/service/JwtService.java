package org.ipn.mx.among.bugs.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;

@Component
public class JwtService {

	@Value("${security.jwt.expiration-time}")
	private long jwtExpiration;

	@Value("${security.jwt.refresh-expiration-time}")
	private long refreshExpiration;

	@Value("${security.jwt.secret}")
	private String jwtSecret;

	private SecretKey secretKey;

	public static final String TOKEN_PREFIX = "Bearer ";
	public static final String HEADER_STRING = "Authorization";
	public static final String COOKIE_NAME = "AMONG_BUGS_TOKEN";
	public static final String REFRESH_COOKIE_NAME = "AMONG_BUGS_REFRESH";
	public static final String TOKEN_TYPE_CLAIM = "type";
	public static final String TOKEN_TYPE_ACCESS = "access";
	public static final String TOKEN_TYPE_REFRESH = "refresh";
	public static final String JTI_CLAIM = "jti";

	@PostConstruct
	void init() {
		byte[] keyBytes = Decoders.BASE64.decode(jwtSecret);
		this.secretKey = Keys.hmacShaKeyFor(keyBytes);
	}

	public String generateToken(Claims extraClaims, String playerId) {
		return Jwts.builder()
				.claims(extraClaims)
				.subject(playerId)
				.issuedAt(new Date(System.currentTimeMillis()))
				.expiration(new Date(System.currentTimeMillis() + jwtExpiration))
				.signWith(secretKey)
				.compact();
	}

	public String generateGuestToken(long guestId, String username) {
		Claims claims = Jwts.claims()
				.add("guest", true)
				.add("username", username)
				.add("roles", "[{\"authority\":\"ROLE_GUEST\"}]")
				.add(TOKEN_TYPE_CLAIM, TOKEN_TYPE_ACCESS)
				.build();
		return generateToken(claims, String.valueOf(guestId));
	}

	public String generateRefreshToken(String playerId, String tokenId) {
		Claims claims = Jwts.claims()
				.add(TOKEN_TYPE_CLAIM, TOKEN_TYPE_REFRESH)
				.add(JTI_CLAIM, tokenId)
				.build();
		return Jwts.builder()
				.claims(claims)
				.subject(playerId)
				.issuedAt(new Date(System.currentTimeMillis()))
				.expiration(new Date(System.currentTimeMillis() + refreshExpiration))
				.signWith(secretKey)
				.compact();
	}

	public Claims extractAllClaims(String token) throws JwtException {
		return Jwts.parser()
				.verifyWith(secretKey)
				.build()
				.parseSignedClaims(token)
				.getPayload();
	}

	public boolean isRefreshToken(Claims claims) {
		return TOKEN_TYPE_REFRESH.equals(claims.get(TOKEN_TYPE_CLAIM, String.class));
	}

	public boolean isAccessToken(Claims claims) {
		String type = claims.get(TOKEN_TYPE_CLAIM, String.class);
		return type == null || TOKEN_TYPE_ACCESS.equals(type);
	}

	public long getExpirationMs() {
		return jwtExpiration;
	}

	public long getRefreshExpirationMs() {
		return refreshExpiration;
	}

}
