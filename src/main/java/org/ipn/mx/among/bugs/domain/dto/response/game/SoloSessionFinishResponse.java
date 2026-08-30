package org.ipn.mx.among.bugs.domain.dto.response.game;

public record SoloSessionFinishResponse(
		int correctAnswers,
		int totalQuestions,
		long completionTimeSeconds,
		Long attemptId
) {
}
