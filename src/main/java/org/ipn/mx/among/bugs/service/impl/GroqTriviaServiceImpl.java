package org.ipn.mx.among.bugs.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.QuestionOptionRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.QuestionRequest;
import org.ipn.mx.among.bugs.service.GroqTriviaService;
import org.ipn.mx.among.bugs.service.MessageHelper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class GroqTriviaServiceImpl implements GroqTriviaService {

	private static final String JSON_SCHEMA = """
			{
			  "title": "string (5-50 chars)",
			  "description": "string (5-200 chars)",
			  "questions": [
			    {
			      "questionText": "string (5-200 chars)",
			      "timeLimit": 30,
			      "trickType": null,
			      "options": [
			        {"text": "string (1-200 chars)", "isCorrect": true},
			        {"text": "string (1-200 chars)", "isCorrect": false},
			        {"text": "string (1-200 chars)", "isCorrect": false},
			        {"text": "string (1-200 chars)", "isCorrect": false}
			      ]
			    }
			  ]
			}
			""";

	private final RestClient restClient;
	private final ObjectMapper objectMapper;
	private final Validator validator;
	private final MessageHelper messages;
	private final String apiKey;
	private final String primaryModel;
	private final String fallbackModel;
	private final double temperature;
	private final int maxCompletionTokens;

	public GroqTriviaServiceImpl(
			ObjectMapper objectMapper,
			Validator validator,
			MessageHelper messages,
			@Value("${groq.api-key:}") String apiKey,
			@Value("${groq.model:qwen/qwen3.6-27b}") String primaryModel,
			@Value("${groq.fallback-model:openai/gpt-oss-20b}") String fallbackModel,
			@Value("${groq.temperature:0.85}") double temperature,
			@Value("${groq.max-completion-tokens:8192}") int maxCompletionTokens,
			@Value("${groq.api-url:https://api.groq.com/openai/v1/chat/completions}") String apiUrl
	) {
		this.objectMapper = objectMapper;
		this.validator = validator;
		this.messages = messages;
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.primaryModel = primaryModel;
		this.fallbackModel = fallbackModel;
		this.temperature = temperature;
		this.maxCompletionTokens = maxCompletionTokens;

		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(20));
		requestFactory.setReadTimeout(Duration.ofSeconds(120));

		this.restClient = RestClient.builder()
				.baseUrl(apiUrl)
				.requestFactory(requestFactory)
				.build();
	}

	@Override
	public CreateTriviaRequest generateTrivia(GenerateTriviaRequest request) {
		if (apiKey.isBlank()) {
			throw new IllegalStateException(messages.get("groq.api.key.missing"));
		}

		Locale locale = LocaleContextHolder.getLocale();
		String userPrompt = buildUserPrompt(request, locale);

		try {
			String content = callGroqWithFallback(userPrompt, locale, request.questionCount());
			CreateTriviaRequest generated = parseGeneratedTrivia(content, request, locale);
			validateGeneratedTrivia(generated);
			return generated;
		} catch (IllegalArgumentException | IllegalStateException ex) {
			throw ex;
		} catch (Exception ex) {
			log.error("Error generando trivia con Groq", ex);
			throw new IllegalStateException(messages.get("groq.generate.failed"));
		}
	}

	private String callGroqWithFallback(String userPrompt, Locale locale, int questionCount) {
		try {
			return callGroq(primaryModel, userPrompt, locale, questionCount);
		} catch (IllegalStateException primaryError) {
			if (fallbackModel == null
					|| fallbackModel.isBlank()
					|| fallbackModel.equals(primaryModel)) {
				throw primaryError;
			}
			log.warn("Groq primary model {} failed, retrying with {}", primaryModel, fallbackModel);
			return callGroq(fallbackModel, userPrompt, locale, questionCount);
		}
	}

	private String callGroq(String model, String userPrompt, Locale locale, int questionCount) {
		try {
			return executeGroqCall(model, userPrompt, locale, questionCount, true);
		} catch (IllegalStateException extendedError) {
			log.warn("Groq call with extended params failed for {}: {}", model, extendedError.getMessage());
			return executeGroqCall(model, userPrompt, locale, questionCount, false);
		}
	}

	private String executeGroqCall(
			String model,
			String userPrompt,
			Locale locale,
			int questionCount,
			boolean extendedParams
	) {
		Map<String, Object> body = buildRequestBody(model, userPrompt, locale, questionCount, extendedParams);

		try {
			String response = restClient.post()
					.contentType(MediaType.APPLICATION_JSON)
					.header("Authorization", "Bearer " + apiKey)
					.body(body)
					.retrieve()
					.body(String.class);

			if (response == null || response.isBlank()) {
				throw new IllegalStateException(messages.get("groq.empty.response"));
			}

			JsonNode root = objectMapper.readTree(response);
			JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
			if (contentNode.isMissingNode() || contentNode.asText().isBlank()) {
				throw new IllegalStateException(messages.get("groq.empty.content"));
			}
			return contentNode.asText();
		} catch (org.springframework.web.client.HttpClientErrorException ex) {
			log.error("Error HTTP llamando a Groq ({}): {}", model, ex.getResponseBodyAsString(), ex);
			String groqMessage = sanitizeGroqError(extractGroqErrorMessage(ex.getResponseBodyAsString()));
			throw new IllegalStateException(messages.get("groq.contact.error", groqMessage));
		} catch (RestClientException ex) {
			log.error("Error HTTP llamando a Groq ({})", model, ex);
			throw new IllegalStateException(messages.get("groq.contact.failed"));
		} catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			log.error("Error parseando respuesta de Groq ({})", model, ex);
			throw new IllegalStateException(messages.get("groq.invalid.response"));
		}
	}

	private Map<String, Object> buildRequestBody(
			String model,
			String userPrompt,
			Locale locale,
			int questionCount,
			boolean extendedParams
	) {
		int tokens = Math.min(maxCompletionTokens, Math.max(2048, questionCount * 700 + 800));

		Map<String, Object> body = new LinkedHashMap<>();
		body.put("model", model);
		body.put("messages", List.of(
				Map.of("role", "system", "content", buildSystemPrompt(locale)),
				Map.of("role", "user", "content", userPrompt)
		));
		body.put("response_format", Map.of("type", "json_object"));
		body.put("temperature", temperature);
		body.put("max_completion_tokens", tokens);

		if (extendedParams) {
			body.put("top_p", 0.92);
		}

		if (extendedParams && model.contains("qwen")) {
			body.put("reasoning_format", "hidden");
			body.put("reasoning_effort", "medium");
		}

		return body;
	}

	private String buildSystemPrompt(Locale locale) {
		if (isEnglish(locale)) {
			return """
					You are an expert trivia writer for a social deduction party game called Among Bugs.
					Respond ONLY with valid JSON. No markdown, no commentary, no code fences.
					Use exactly this JSON shape:
					""" + JSON_SCHEMA + """
					
					Rules:
					- Write ALL text fields in natural English (US).
					- Each question must have exactly 4 options and only one with isCorrect true.
					- Wrong options must be plausible, not joke answers or "all of the above".
					- Mix easy, medium and hard questions. Avoid trivia clichés and overly obvious facts.
					- Prefer specific questions (names, dates, mechanisms, contrasts) over vague ones.
					- Vary question styles: who/what/when/why/how, comparisons, cause-effect, "which is NOT".
					- Do not repeat the same structure in every question.
					- Shuffle where the correct answer appears (not always first).
					- timeLimit must be 30 unless the question is clearly harder (then 45).
					- trickType must always be null.
					- Do not include extra fields.
					""";
		}

		return """
				Eres un experto en diseñar trivias para un juego social llamado Among Bugs.
				Responde SOLO con JSON valido. Sin markdown, sin explicaciones, sin bloques de codigo.
				Usa exactamente esta forma JSON:
				""" + JSON_SCHEMA + """
				
				Reglas:
				- Escribe TODO el texto en espanol mexicano natural (es-MX).
				- Cada pregunta debe tener exactamente 4 opciones y solo una con isCorrect true.
				- Las opciones incorrectas deben ser creibles, no bromas ni "todas las anteriores".
				- Mezcla preguntas faciles, medias y dificiles. Evita cliches y datos demasiado obvios.
				- Prefiere preguntas concretas (nombres, fechas, mecanismos, contrastes) sobre preguntas vagas.
				- Varia el estilo: quien/que/cuando/por que/como, comparaciones, causa-efecto, "cual NO es".
				- No repitas la misma estructura en todas las preguntas.
				- Varia la posicion de la respuesta correcta (no siempre la primera).
				- timeLimit debe ser 30 salvo que la pregunta sea claramente mas dificil (entonces 45).
				- trickType siempre null.
				- No incluyas campos extra.
				""";
	}

	private String buildUserPrompt(GenerateTriviaRequest request, Locale locale) {
		String topic = request.prompt().trim();
		int count = request.questionCount();

		if (isEnglish(locale)) {
			return """
					Topic: %s
					Generate exactly %d multiple-choice questions in English.
					Quality bar:
					- Cover different subtopics within the theme when possible.
					- At least one medium and one hard question if count >= 3.
					- Distractors should sound reasonable to someone who only half-knows the topic.
					- Title and description should feel like a fun game night, not a school exam.
					""".formatted(topic, count);
		}

		return """
				Tema: %s
				Genera exactamente %d preguntas de opcion multiple en espanol (es-MX).
				Nivel de calidad:
				- Cubre distintos subtemas dentro del tema cuando sea posible.
				- Si hay %d o mas preguntas, incluye al menos una media y una dificil.
				- Los distractores deben sonar razonables para quien solo conoce a medias el tema.
				- El titulo y la descripcion deben sentirse como noche de juego, no como examen escolar.
				""".formatted(topic, count, count);
	}

	private CreateTriviaRequest parseGeneratedTrivia(
			String jsonContent,
			GenerateTriviaRequest request,
			Locale locale
	) throws Exception {
		JsonNode root = objectMapper.readTree(jsonContent);
		String topic = request.prompt().trim();
		String titleFallback = isEnglish(locale) ? "Trivia: " + topic : "Trivia: " + topic;
		String descriptionFallback = isEnglish(locale)
				? "Questions about " + topic
				: "Preguntas sobre " + topic;

		String title = sanitizeText(root.path("title").asText(""), 5, 50, titleFallback);
		String description = sanitizeText(root.path("description").asText(""), 5, 200, descriptionFallback);

		Set<QuestionRequest> questions = new LinkedHashSet<>();
		JsonNode questionsNode = root.path("questions");
		if (!questionsNode.isArray() || questionsNode.isEmpty()) {
			throw new IllegalArgumentException(messages.get("groq.no.valid.questions"));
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

	private void validateGeneratedTrivia(CreateTriviaRequest generated) {
		Set<ConstraintViolation<CreateTriviaRequest>> violations = validator.validate(generated);
		if (!violations.isEmpty()) {
			String details = violations.stream()
					.map(v -> v.getPropertyPath() + ": " + v.getMessage())
					.collect(Collectors.joining(", "));
			throw new IllegalArgumentException(messages.get("groq.validation.failed", details));
		}
	}

	private boolean isEnglish(Locale locale) {
		return locale != null && locale.getLanguage().toLowerCase(Locale.ROOT).startsWith("en");
	}

	private String extractGroqErrorMessage(String responseBody) {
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

	private String sanitizeGroqError(String message) {
		if (message == null || message.isBlank()) {
			return "error desconocido";
		}
		String cleaned = message.trim().replaceAll("\\s+", " ");
		return cleaned.length() > 220 ? cleaned.substring(0, 220) + "…" : cleaned;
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
