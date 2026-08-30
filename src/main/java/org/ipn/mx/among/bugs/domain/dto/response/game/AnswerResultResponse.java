package org.ipn.mx.among.bugs.domain.dto.response.game;

public record AnswerResultResponse(
		boolean correct,
		boolean timedOut,
		int correctAnswers,
		int totalQuestions,
		boolean finished,
		PlayQuestionResponse nextQuestion,
		Long attemptId
) {
}
