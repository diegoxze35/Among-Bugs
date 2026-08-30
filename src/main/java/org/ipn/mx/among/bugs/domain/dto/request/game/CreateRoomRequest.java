package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.ipn.mx.among.bugs.domain.entity.enums.GameMode;

public record CreateRoomRequest(
		@NotNull Long triviaId,
		@NotNull GameMode mode,
		@Min(1) @Max(100) int targetScore,
		@Min(2) @Max(30) int maxPlayers
) {
}
