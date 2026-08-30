package org.ipn.mx.among.bugs.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.request.game.SubmitAnswerRequest;
import org.ipn.mx.among.bugs.domain.dto.response.game.*;
import org.ipn.mx.among.bugs.service.SoloGameService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/solo")
@RequiredArgsConstructor
public class SoloGameController {

	private final SoloGameService soloGameService;

	@PostMapping("/start/{triviaId}")
	@ResponseStatus(HttpStatus.CREATED)
	public SoloSessionStartResponse start(@PathVariable Long triviaId, @AuthenticationPrincipal Long playerId) {
		return soloGameService.startSession(playerId, triviaId);
	}

	@GetMapping("/{sessionToken}/question")
	public PlayQuestionResponse currentQuestion(
			@PathVariable String sessionToken,
			@AuthenticationPrincipal Long playerId
	) {
		return soloGameService.getCurrentQuestion(sessionToken, playerId);
	}

	@PostMapping("/{sessionToken}/answer")
	public AnswerResultResponse answer(
			@PathVariable String sessionToken,
			@AuthenticationPrincipal Long playerId,
			@Valid @RequestBody SubmitAnswerRequest request
	) {
		return soloGameService.submitAnswer(sessionToken, playerId, request.optionIndex());
	}

	@PostMapping("/{sessionToken}/finish")
	public SoloSessionFinishResponse finish(
			@PathVariable String sessionToken,
			@AuthenticationPrincipal Long playerId
	) {
		return soloGameService.finishSession(sessionToken, playerId);
	}
}
