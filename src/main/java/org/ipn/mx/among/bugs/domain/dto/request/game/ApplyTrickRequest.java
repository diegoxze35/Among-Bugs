package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.constraints.NotNull;
import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;

public record ApplyTrickRequest(
		@NotNull Long targetPlayerId,
		@NotNull TrickType trickType
) {
}
