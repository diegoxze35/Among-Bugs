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

	@Value("${security.jwt.secret}")
	private String jwtSecret;

	private SecretKey secretKey;

	public static final String TOKEN_PREFIX = "Bearer ";
	public static final String HEADER_STRING = "Authorization";
	public static final String COOKIE_NAME = "AMONG_BUGS_TOKEN";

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
				.build();
		return generateToken(claims, String.valueOf(guestId));
	}

	public Claims extractAllClaims(String token) throws JwtException {
		return Jwts.parser()
				.verifyWith(secretKey)
				.build()
				.parseSignedClaims(token)
				.getPayload();
	}

	public long getExpirationMs() {
		return jwtExpiration;
	}

}
