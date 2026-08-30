package org.ipn.mx.among.bugs.domain.dto.response.game;

public record EjectionRevealResponse(
		Long playerId,
		String username,
		boolean wasTraitor,
		boolean skipped,
		Long revealEndsAtMs
) {
}
