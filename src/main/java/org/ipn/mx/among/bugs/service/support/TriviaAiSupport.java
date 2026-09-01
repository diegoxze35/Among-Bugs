package org.ipn.mx.among.bugs.service.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.QuestionOptionRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.QuestionRequest;
import org.ipn.mx.among.bugs.service.MessageHelper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class TriviaAiSupport {

	private final ObjectMapper objectMapper;
	private final Validator validator;
	private final MessageHelper messages;

	public TriviaAiSupport(ObjectMapper objectMapper, Validator validator, MessageHelper messages) {
		this.objectMapper = objectMapper;
		this.validator = validator;
		this.messages = messages;
	}

	public String buildSystemPrompt(Locale locale) {
		if (isEnglish(locale)) {
			return """
					You write high-quality party-game trivia. Reply with JSON only (no markdown).
					Shape: {"title":"","description":"","questions":[{"questionText":"","timeLimit":30,"trickType":null,"options":[{"text":"","isCorrect":true|false}]}]}
					Rules: exactly 4 options per question, one correct; all text in English (US); mix easy/medium/hard;
					plausible wrong answers; specific facts; varied question styles; shuffle correct position; trickType always null.
					""";
		}
		return """
				Escribes trivias de calidad para un juego social. Responde solo JSON (sin markdown).
				Forma: {"title":"","description":"","questions":[{"questionText":"","timeLimit":30,"trickType":null,"options":[{"text":"","isCorrect":true|false}]}]}
				Reglas: 4 opciones por pregunta, una correcta; todo en espanol mexicano; mezcla facil/media/dificil;
				distractores creibles; datos concretos; estilos variados; mezcla posicion de la correcta; trickType siempre null.
				""";
	}

	public String buildUserPrompt(GenerateTriviaRequest request, Locale locale) {
		String topic = request.prompt().trim();
		int count = request.questionCount();

		if (isEnglish(locale)) {
			return """
					Topic: %s
					Generate exactly %d multiple-choice questions.
					Cover subtopics when possible. At least one medium and one hard if count >= 3.
					Title and description should feel fun, not like a school exam.
					""".formatted(topic, count);
		}

		return """
				Tema: %s
				Genera exactamente %d preguntas de opcion multiple.
				Cubre subtemas si puedes. Si hay %d o mas, incluye al menos una media y una dificil.
				Titulo y descripcion con tono de juego, no de examen.
				""".formatted(topic, count, count);
	}

	public CreateTriviaRequest parseGeneratedTrivia(
			String jsonContent,
			GenerateTriviaRequest request,
			Locale locale
	) throws Exception {
		JsonNode root = objectMapper.readTree(jsonContent);
		String topic = request.prompt().trim();
		String titleFallback = "Trivia: " + topic;
		String descriptionFallback = isEnglish(locale)
				? "Questions about " + topic
				: "Preguntas sobre " + topic;

		String title = sanitizeText(root.path("title").asText(""), 5, 50, titleFallback);
		String description = sanitizeText(root.path("description").asText(""), 5, 200, descriptionFallback);

		Set<QuestionRequest> questions = new LinkedHashSet<>();
		JsonNode questionsNode = root.path("questions");
		if (!questionsNode.isArray() || questionsNode.isEmpty()) {
			throw new IllegalArgumentException(messages.get("ai.no.valid.questions"));
		}

		int limit = Math.min(request.questionCount(), questionsNode.size());
		for (int i = 0; i < limit; i++) {
			JsonNode qNode = questionsNode.get(i);
			String questionFallback = isEnglish(locale)
					? "Question " + (i + 1) + " about " + topic
					: "Pregunta " + (i + 1) + " sobre " + topic;
			String questionText = sanitizeText(qNode.path("questionText").asText(""), 5, 200, questionFallback);

			List<QuestionOptionRequest> options = new ArrayList<>();
			JsonNode optionsNode = qNode.path("options");
			if (optionsNode.isArray()) {
				for (JsonNode optNode : optionsNode) {
					String text = sanitizeOptionText(optNode.path("text").asText(""));
					if (text == null) {
						continue;
					}
					boolean isCorrect = optNode.path("isCorrect").asBoolean(false);
					options.add(new QuestionOptionRequest(text, isCorrect));
				}
			}

			while (options.size() < 4) {
				char label = (char) ('A' + options.size());
				String placeholder = isEnglish(locale) ? "Option " + label : "Opcion " + label;
				options.add(new QuestionOptionRequest(placeholder, false));
			}
			if (options.size() > 4) {
				options = new ArrayList<>(options.subList(0, 4));
			}

			options = ensureSingleCorrect(options);
			options = shuffleOptions(options, questionText.hashCode() + i * 17L);

			int timeLimit = qNode.path("timeLimit").asInt(30);
			if (timeLimit < 10 || timeLimit > 120) {
				timeLimit = 30;
			}

			questions.add(new QuestionRequest(questionText, options, timeLimit, null));
		}

		return new CreateTriviaRequest(title, description, request.isPublic(), questions);
	}

	public void validateGeneratedTrivia(CreateTriviaRequest generated) {
		Set<ConstraintViolation<CreateTriviaRequest>> violations = validator.validate(generated);
		if (!violations.isEmpty()) {
			String details = violations.stream()
					.map(v -> v.getPropertyPath() + ": " + v.getMessage())
					.collect(Collectors.joining(", "));
			throw new IllegalArgumentException(messages.get("ai.validation.failed", details));
		}
	}

	public String extractErrorMessage(String responseBody) {
		if (responseBody == null || responseBody.isBlank()) {
			return "respuesta vacia";
		}
		try {
			JsonNode errorNode = objectMapper.readTree(responseBody).path("error").path("message");
			if (!errorNode.isMissingNode()) {
				return errorNode.asText();
			}
		} catch (Exception ignored) {
		}
		return responseBody.length() > 220 ? responseBody.substring(0, 220) : responseBody;
	}

	public String sanitizeError(String message) {
		if (message == null || message.isBlank()) {
			return "error desconocido";
		}
		String cleaned = message.trim().replaceAll("\\s+", " ");
		return cleaned.length() > 220 ? cleaned.substring(0, 220) + "…" : cleaned;
	}

	public int outputTokenBudget(int questionCount, int configuredMax) {
		return Math.min(configuredMax, Math.max(1800, questionCount * 550 + 600));
	}

	public boolean isEnglish(Locale locale) {
		return locale != null && locale.getLanguage().toLowerCase(Locale.ROOT).startsWith("en");
	}

	private String sanitizeText(String value, int minLength, int maxLength, String fallback) {
		String cleaned = value == null ? "" : value.trim().replaceAll("\\s+", " ");
		if (cleaned.length() < minLength) {
			cleaned = fallback;
		}
		if (cleaned.length() < minLength) {
			cleaned = (cleaned + ".....").substring(0, Math.min(minLength, maxLength));
		}
		if (cleaned.length() > maxLength) {
			cleaned = cleaned.substring(0, maxLength).trim();
		}
		return cleaned;
	}

	private String sanitizeOptionText(String value) {
		if (value == null) {
			return null;
		}
		String cleaned = value.trim().replaceAll("\\s+", " ");
		if (cleaned.isEmpty()) {
			return null;
		}
		if (cleaned.length() > 200) {
			cleaned = cleaned.substring(0, 200).trim();
		}
		return cleaned;
	}

	private List<QuestionOptionRequest> ensureSingleCorrect(List<QuestionOptionRequest> options) {
		List<QuestionOptionRequest> normalized = new ArrayList<>(options);
		int firstCorrect = -1;
		for (int i = 0; i < normalized.size(); i++) {
			if (Boolean.TRUE.equals(normalized.get(i).isCorrect())) {
				if (firstCorrect == -1) {
					firstCorrect = i;
				} else {
					normalized.set(i, new QuestionOptionRequest(normalized.get(i).text(), false));
				}
			}
		}
		if (firstCorrect == -1) {
			normalized.set(0, new QuestionOptionRequest(normalized.get(0).text(), true));
		}
		return normalized;
	}

	private List<QuestionOptionRequest> shuffleOptions(List<QuestionOptionRequest> options, long seed) {
		List<QuestionOptionRequest> shuffled = new ArrayList<>(options);
		Collections.shuffle(shuffled, new Random(seed));
		return shuffled;
	}
}
