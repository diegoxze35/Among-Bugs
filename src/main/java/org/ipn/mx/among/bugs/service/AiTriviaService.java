package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;

public interface AiTriviaService {

	CreateTriviaRequest generateTrivia(GenerateTriviaRequest request);
}
