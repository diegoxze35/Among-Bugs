package org.ipn.mx.among.bugs.domain.dto.response.game;

public record SoloSessionStartResponse(
		String sessionToken,
		String triviaTitle,
		int totalQuestions,
		PlayQuestionResponse firstQuestion
) {
}
