package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;

/**
 * Crea una sala TEAM con trivia efímera (manual o Groq).
 * Debe enviarse exactamente uno de: trivia | generate.
 */
public record CreateRoomRequest(
		@Min(1) @Max(100) int targetScore,
		@Valid CreateTriviaRequest trivia,
		@Valid GenerateTriviaRequest generate
) {
}
