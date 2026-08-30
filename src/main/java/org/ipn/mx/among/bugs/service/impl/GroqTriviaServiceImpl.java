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
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class GroqTriviaServiceImpl implements GroqTriviaService {

	private static final String SYSTEM_PROMPT = """
			Eres un generador de trivias educativas en español para un juego llamado Among Bugs.
			Responde SOLO con JSON valido, sin markdown ni texto extra.
			El JSON debe tener exactamente esta forma:
			{
			  "title": "string de 5 a 50 caracteres",
			  "description": "string de 5 a 200 caracteres",
			  "questions": [
			    {
			      "questionText": "string de 5 a 200 caracteres",
			      "timeLimit": 30,
			      "trickType": null,
			      "options": [
			        {"text": "string de 5 a 200 caracteres", "isCorrect": true},
			        {"text": "string de 5 a 200 caracteres", "isCorrect": false},
			        {"text": "string de 5 a 200 caracteres", "isCorrect": false},
			        {"text": "string de 5 a 200 caracteres", "isCorrect": false}
			      ]
			    }
			  ]
			}
			Reglas:
			- Cada pregunta debe tener exactamente 4 opciones y solo una con isCorrect true.
			- Las preguntas deben ser claras, variadas y apropiadas para un concurso universitario.
			- No incluyas campos extra.
			""";

	private final RestClient restClient;
	private final ObjectMapper objectMapper;
	private final Validator validator;
	private final MessageHelper messages;
	private final String apiKey;
	private final String model;

	public GroqTriviaServiceImpl(
			ObjectMapper objectMapper,
			Validator validator,
			MessageHelper messages,
			@Value("${groq.api-key:}") String apiKey,
			@Value("${groq.model:openai/gpt-oss-120b}") String model,
			@Value("${groq.api-url:https://api.groq.com/openai/v1/chat/completions}") String apiUrl
	) {
		this.objectMapper = objectMapper;
		this.validator = validator;
		this.messages = messages;
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.model = model;
		this.restClient = RestClient.builder()
				.baseUrl(apiUrl)
				.build();
	}

	@Override
	public CreateTriviaRequest generateTrivia(GenerateTriviaRequest request) {
		if (apiKey.isBlank()) {
			throw new IllegalStateException(messages.get("groq.api.key.missing"));
		}

		String userPrompt = """
				Tema o prompt: %s
				Genera exactamente %d preguntas de opcion multiple.
				""".formatted(request.prompt().trim(), request.questionCount());

		try {
			String content = callGroq(userPrompt);
			CreateTriviaRequest generated = parseGeneratedTrivia(content, request);
			validateGeneratedTrivia(generated);
			return generated;
		} catch (IllegalArgumentException | IllegalStateException ex) {
			throw ex;
		} catch (Exception ex) {
			log.error("Error generando trivia con Groq", ex);
			throw new IllegalStateException(messages.get("groq.generate.failed"));
		}
	}

	private String callGroq(String userPrompt) {
		Map<String, Object> body = Map.of(
				"model", model,
				"messages", List.of(
						Map.of("role", "system", "content", SYSTEM_PROMPT),
						Map.of("role", "user", "content", userPrompt)
				),
				"response_format", Map.of("type", "json_object"),
				"temperature", 0.6
		);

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
			log.error("Error HTTP llamando a Groq: {}", ex.getResponseBodyAsString(), ex);
			String groqMessage = extractGroqErrorMessage(ex.getResponseBodyAsString());
			if (groqMessage.contains("model") || groqMessage.contains("Model")) {
				throw new IllegalStateException(messages.get("groq.contact.error", model));
			}
			throw new IllegalStateException(messages.get("groq.contact.error", groqMessage));
		} catch (RestClientException ex) {
			log.error("Error HTTP llamando a Groq", ex);
			throw new IllegalStateException(messages.get("groq.contact.failed"));
		} catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			log.error("Error parseando respuesta de Groq", ex);
			throw new IllegalStateException(messages.get("groq.invalid.response"));
		}
	}

	private CreateTriviaRequest parseGeneratedTrivia(String jsonContent, GenerateTriviaRequest request) throws Exception {
		JsonNode root = objectMapper.readTree(jsonContent);
		String title = sanitizeText(root.path("title").asText(""), 5, 50, "Trivia " + request.prompt().trim());
		String description = sanitizeText(
				root.path("description").asText(""),
				5,
				200,
				"Trivia generada sobre " + request.prompt().trim()
		);

		Set<QuestionRequest> questions = new LinkedHashSet<>();
		JsonNode questionsNode = root.path("questions");
		if (!questionsNode.isArray() || questionsNode.isEmpty()) {
			throw new IllegalArgumentException(messages.get("groq.no.valid.questions"));
		}

		int limit = Math.min(request.questionCount(), questionsNode.size());
		for (int i = 0; i < limit; i++) {
			JsonNode qNode = questionsNode.get(i);
			String questionText = sanitizeText(
					qNode.path("questionText").asText(""),
					5,
					200,
					"Pregunta " + (i + 1) + " sobre " + request.prompt().trim()
			);

			List<QuestionOptionRequest> options = new ArrayList<>();
			JsonNode optionsNode = qNode.path("options");
			if (optionsNode.isArray()) {
				for (JsonNode optNode : optionsNode) {
					String text = sanitizeText(optNode.path("text").asText(""), 5, 200, "Opcion invalida");
					boolean isCorrect = optNode.path("isCorrect").asBoolean(false);
					options.add(new QuestionOptionRequest(text, isCorrect));
				}
			}

			while (options.size() < 4) {
				options.add(new QuestionOptionRequest("Opcion adicional " + (options.size() + 1), false));
			}
			if (options.size() > 4) {
				options = new ArrayList<>(options.subList(0, 4));
			}

			long correctCount = options.stream().filter(QuestionOptionRequest::isCorrect).count();
			if (correctCount != 1) {
				options = options.stream()
						.map(opt -> new QuestionOptionRequest(opt.text(), false))
						.collect(Collectors.toList());
				options.set(0, new QuestionOptionRequest(options.get(0).text(), true));
			}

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
		return responseBody.length() > 180 ? responseBody.substring(0, 180) : responseBody;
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
}
