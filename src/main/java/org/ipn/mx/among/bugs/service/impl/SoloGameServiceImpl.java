package org.ipn.mx.among.bugs.service.impl;

import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.response.game.*;
import org.ipn.mx.among.bugs.domain.dto.response.trivia.TriviaAttemptResponse;
import org.ipn.mx.among.bugs.domain.entity.Question;
import org.ipn.mx.among.bugs.domain.entity.SoloGameSession;
import org.ipn.mx.among.bugs.domain.entity.Trivia;
import org.ipn.mx.among.bugs.domain.entity.enums.SessionStatus;
import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;
import org.ipn.mx.among.bugs.domain.entity.json.QuestionOption;
import org.ipn.mx.among.bugs.repository.game.SoloGameSessionRepository;
import org.ipn.mx.among.bugs.repository.trivia.TriviaRepository;
import org.ipn.mx.among.bugs.service.MessageHelper;
import org.ipn.mx.among.bugs.service.SoloGameService;
import org.ipn.mx.among.bugs.service.TrickEngine;
import org.ipn.mx.among.bugs.service.TriviaService;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.SubmitTriviaAttemptRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SoloGameServiceImpl implements SoloGameService {

	private final SoloGameSessionRepository sessionRepository;
	private final TriviaRepository triviaRepository;
	private final TriviaService triviaService;
	private final MessageHelper messages;

	@Override
	@Transactional
	public SoloSessionStartResponse startSession(Long playerId, Long triviaId) {
		Trivia trivia = loadTrivia(triviaId);
		List<Question> questions = sortedQuestions(trivia);

		SoloGameSession session = SoloGameSession.create(playerId, triviaId, questions.size());
		sessionRepository.save(session);

		PlayQuestionResponse firstQuestion = buildQuestionView(session, questions.get(0), 1, questions.size());

		return new SoloSessionStartResponse(
				session.getSessionToken(),
				trivia.getTitle(),
				questions.size(),
				firstQuestion
		);
	}

	@Override
	@Transactional(readOnly = true)
	public PlayQuestionResponse getCurrentQuestion(String sessionToken, Long playerId) {
		SoloGameSession session = loadActiveSession(sessionToken, playerId);
		List<Question> questions = sortedQuestions(loadTrivia(session.getTriviaId()));

		if (session.getCurrentQuestionIndex() >= questions.size()) {
			throw new IllegalStateException(messages.get("solo.session.finished"));
		}

		Question question = questions.get(session.getCurrentQuestionIndex());
		return buildQuestionView(session, question, session.getCurrentQuestionIndex() + 1, questions.size());
	}

	@Override
	@Transactional
	public AnswerResultResponse submitAnswer(String sessionToken, Long playerId, int optionIndex) {
		SoloGameSession session = loadActiveSession(sessionToken, playerId);
		List<Question> questions = sortedQuestions(loadTrivia(session.getTriviaId()));
		Question current = questions.get(session.getCurrentQuestionIndex());

		long elapsed = Duration.between(session.getQuestionStartedAt(), LocalDateTime.now()).getSeconds();
		int effectiveLimit = TrickEngine.applyQuestionTrick(current, seed(session, playerId)).effectiveTimeLimit();
		boolean timedOut = elapsed > effectiveLimit;

		boolean correct = false;
		if (!timedOut && optionIndex >= 0 && optionIndex < current.getOptions().size()) {
			correct = current.getOptions().get(optionIndex).getIsCorrect();
		}

		if (correct) {
			session.setCorrectAnswers(session.getCorrectAnswers() + 1);
		}

		session.setElapsedSeconds(session.getElapsedSeconds() + Math.min(elapsed, effectiveLimit));
		session.setCurrentQuestionIndex(session.getCurrentQuestionIndex() + 1);

		boolean finished = session.getCurrentQuestionIndex() >= questions.size();
		PlayQuestionResponse nextQuestion = null;
		Long attemptId = null;

		if (finished) {
			session.setStatus(SessionStatus.FINISHED);
			TriviaAttemptResponse attempt = triviaService.submitAttempt(
					playerId,
					new SubmitTriviaAttemptRequest(
							session.getTriviaId(),
							session.getCorrectAnswers(),
							session.getTotalQuestions(),
							session.getElapsedSeconds()
					)
			);
			attemptId = attempt.id();
		} else {
			session.setQuestionStartedAt(LocalDateTime.now());
			Question next = questions.get(session.getCurrentQuestionIndex());
			nextQuestion = buildQuestionView(
					session, next, session.getCurrentQuestionIndex() + 1, questions.size()
			);
		}

		sessionRepository.save(session);

		return new AnswerResultResponse(
				correct,
				timedOut,
				session.getCorrectAnswers(),
				session.getTotalQuestions(),
				finished,
				nextQuestion,
				attemptId
		);
	}

	@Override
	@Transactional
	public SoloSessionFinishResponse finishSession(String sessionToken, Long playerId) {
		SoloGameSession session = loadActiveSession(sessionToken, playerId);
		session.setStatus(SessionStatus.FINISHED);
		sessionRepository.save(session);

		TriviaAttemptResponse attempt = triviaService.submitAttempt(
				playerId,
				new SubmitTriviaAttemptRequest(
						session.getTriviaId(),
						session.getCorrectAnswers(),
						session.getTotalQuestions(),
						session.getElapsedSeconds()
				)
		);

		return new SoloSessionFinishResponse(
				session.getCorrectAnswers(),
				session.getTotalQuestions(),
				session.getElapsedSeconds(),
				attempt.id()
		);
	}

	private SoloGameSession loadActiveSession(String sessionToken, Long playerId) {
		return sessionRepository.findBySessionTokenAndPlayerIdAndStatus(
						sessionToken, playerId, SessionStatus.ACTIVE
				)
				.orElseThrow(() -> new IllegalArgumentException(messages.get("solo.session.not.found")));
	}

	private Trivia loadTrivia(Long triviaId) {
		return triviaRepository.findById(triviaId)
				.orElseThrow(() -> new IllegalArgumentException(messages.get("trivia.not.found")));
	}

	private List<Question> sortedQuestions(Trivia trivia) {
		return trivia.getQuestions().stream()
				.sorted(Comparator.comparing(Question::getId))
				.toList();
	}

	private PlayQuestionResponse buildQuestionView(
			SoloGameSession session, Question question, int number, int total
	) {
		TrickEngine.TrickResult trick = TrickEngine.applyQuestionTrick(question, seed(session, session.getPlayerId()));
		long now = System.currentTimeMillis();
		long deadline = now + (trick.effectiveTimeLimit() * 1000L);

		List<SafeOptionResponse> options = new ArrayList<>();
		for (int i = 0; i < question.getOptions().size(); i++) {
			QuestionOption option = question.getOptions().get(i);
			options.add(new SafeOptionResponse(option.getText(), i));
		}

		return new PlayQuestionResponse(
				question.getId(),
				number,
				total,
				trick.displayText(),
				trick.effectiveTimeLimit(),
				now,
				deadline,
				trick.trickType(),
				trick.displayStyle(),
				trickMessage(trick.trickType()),
				options,
				null
		);
	}

	private long seed(SoloGameSession session, Long playerId) {
		return session.getId() * 31L + playerId * 17L + session.getCurrentQuestionIndex();
	}

	private String trickMessage(TrickType trickType) {
		if (trickType == null) {
			return null;
		}
		return switch (trickType) {
			case REDUCE_TIME -> "El tiempo se ha reducido a la mitad";
			case UPSIDE_DOWN -> "El texto está al revés";
			case REVERSE_TEXT -> "El texto está invertido";
			case SHUFFLE_WORDS -> "Las palabras están mezcladas";
		};
	}
}
