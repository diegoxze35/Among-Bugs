package org.ipn.mx.among.bugs.domain.dto.request.game;

/**
 * targetPlayerId null = skip (no expulsar).
 */
public record VotePlayerRequest(
		Long targetPlayerId,
		Boolean skip
) {
	public boolean isSkip() {
		return Boolean.TRUE.equals(skip) || targetPlayerId == null;
	}
}
