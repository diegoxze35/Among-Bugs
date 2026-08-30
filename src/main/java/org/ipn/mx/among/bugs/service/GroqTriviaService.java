package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;

public interface GroqTriviaService {

	CreateTriviaRequest generateTrivia(GenerateTriviaRequest request);
}
