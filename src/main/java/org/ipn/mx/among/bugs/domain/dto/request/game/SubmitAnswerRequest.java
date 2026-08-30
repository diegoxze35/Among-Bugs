package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.constraints.Min;

public record SubmitAnswerRequest(@Min(0) int optionIndex) {
}
