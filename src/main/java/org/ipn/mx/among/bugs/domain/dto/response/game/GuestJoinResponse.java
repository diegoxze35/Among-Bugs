package org.ipn.mx.among.bugs.domain.dto.response.game;

public record GuestJoinResponse(
		String token,
		Long playerId,
		String username,
		String code,
		RoomStateResponse state
) {
}
