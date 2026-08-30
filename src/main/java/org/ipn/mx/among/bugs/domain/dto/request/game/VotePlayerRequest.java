package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.constraints.NotNull;

public record VotePlayerRequest(@NotNull Long targetPlayerId) {
}
