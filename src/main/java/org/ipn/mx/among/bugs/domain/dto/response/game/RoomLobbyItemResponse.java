package org.ipn.mx.among.bugs.domain.dto.response.game;

import java.time.LocalDateTime;

public record RoomLobbyItemResponse(
		String code,
		String triviaTitle,
		String hostUsername,
		int playerCount,
		int maxPlayers,
		int targetScore,
		LocalDateTime createdAt
) {
}
