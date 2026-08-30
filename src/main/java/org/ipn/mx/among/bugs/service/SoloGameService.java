package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.response.game.*;

public interface SoloGameService {

	SoloSessionStartResponse startSession(Long playerId, Long triviaId);

	PlayQuestionResponse getCurrentQuestion(String sessionToken, Long playerId);

	AnswerResultResponse submitAnswer(String sessionToken, Long playerId, int optionIndex);

	SoloSessionFinishResponse finishSession(String sessionToken, Long playerId);
}
