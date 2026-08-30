package org.ipn.mx.among.bugs.domain.dto.response.game;

import org.ipn.mx.among.bugs.domain.entity.enums.PlayerRole;

public record RoomPlayerResponse(
		Long playerId,
		String username,
		PlayerRole role,
		boolean alive,
		int score,
		int tricksUsedThisRound,
		boolean answeredThisRound,
		boolean traitorUiMode,
		boolean guest
) {
}
