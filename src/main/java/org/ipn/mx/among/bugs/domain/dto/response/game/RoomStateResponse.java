package org.ipn.mx.among.bugs.domain.dto.response.game;

import org.ipn.mx.among.bugs.domain.entity.enums.GameMode;
import org.ipn.mx.among.bugs.domain.entity.enums.RoomStatus;

import java.util.List;

public record RoomStateResponse(
		String code,
		Long hostPlayerId,
		Long triviaId,
		String triviaTitle,
		GameMode mode,
		RoomStatus status,
		int targetScore,
		int teamScore,
		int currentRound,
		int maxPlayers,
		String winnerMessage,
		List<RoomPlayerResponse> players,
		PlayQuestionResponse myQuestion,
		PlayQuestionResponse projectionQuestion,
		List<VoteTallyResponse> voteTally,
		boolean canApplyTrick,
		int tricksRemaining,
		boolean viewerIsHost,
		Long roleRevealEndsAtMs,
		EjectionRevealResponse ejectionReveal,
		int roundsUntilVote,
		int skipVotes,
		int answeredCount,
		int expectedAnswerCount,
		Integer correctOptionIndex,
		Long answerRevealEndsAtMs,
		Long roundDeadlineMs,
		int contributionPerCorrect,
		int teamScorePercent,
		Long traitorPlayerId
) {
}
