package org.ipn.mx.among.bugs.domain.dto.response.game;

import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;

import java.util.List;

public record PlayQuestionResponse(
		Long questionId,
		int questionNumber,
		int totalQuestions,
		String displayText,
		int timeLimitSeconds,
		long serverTimeMs,
		long questionDeadlineMs,
		TrickType trickType,
		String displayStyle,
		String trickMessage,
		List<SafeOptionResponse> options,
		Integer correctOptionIndex
) {
}
