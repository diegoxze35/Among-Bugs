package org.ipn.mx.among.bugs.domain.dto.response.game;

import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;

public record TrickAppliedEvent(
		String roomCode,
		Long fromPlayerId,
		Long targetPlayerId,
		TrickType trickType,
		String message,
		PlayQuestionResponse updatedQuestion
) {
}
