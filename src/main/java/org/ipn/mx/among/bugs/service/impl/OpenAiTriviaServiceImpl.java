package org.ipn.mx.among.bugs.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;
import org.ipn.mx.among.bugs.service.AiTriviaService;
import org.ipn.mx.among.bugs.service.MessageHelper;
import org.ipn.mx.among.bugs.service.support.TriviaAiSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Slf4j
@Service
public class OpenAiTriviaServiceImpl implements AiTriviaService {

	private final RestClient restClient;
	private final ObjectMapper objectMapper;
	private final TriviaAiSupport support;
	private final MessageHelper messages;
	private final String apiKey;
	private final String model;
	private final double temperature;
	private final int maxCompletionTokens;

	public OpenAiTriviaServiceImpl(
			ObjectMapper objectMapper,
			TriviaAiSupport support,
			MessageHelper messages,
			@Value("${openai.api-key:}") String apiKey,
			@Value("${openai.model:gpt-4o-mini}") String model,
			@Value("${openai.temperature:0.85}") double temperature,
			@Value("${openai.max-completion-tokens:4096}") int maxCompletionTokens,
			@Value("${openai.api-url:https://api.openai.com/v1/chat/completions}") String apiUrl
	) {
		this.objectMapper = objectMapper;
		this.support = support;
		this.messages = messages;
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.model = model;
		this.temperature = temperature;
		this.maxCompletionTokens = maxCompletionTokens;

		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(20));
		requestFactory.setReadTimeout(Duration.ofSeconds(180));

		this.restClient = RestClient.builder()
				.baseUrl(apiUrl)
				.requestFactory(requestFactory)
				.build();
	}

	@Override
	public CreateTriviaRequest generateTrivia(GenerateTriviaRequest request) {
		if (apiKey.isBlank()) {
			throw new IllegalStateException(messages.get("ai.api.key.missing"));
		}

		Locale locale = LocaleContextHolder.getLocale();
		String userPrompt = support.buildUserPrompt(request, locale);

		try {
			String content = callOpenAi(userPrompt, locale, request.questionCount());
			CreateTriviaRequest generated = support.parseGeneratedTrivia(content, request, locale);
			support.validateGeneratedTrivia(generated);
			return generated;
		} catch (IllegalArgumentException | IllegalStateException ex) {
			throw ex;
		} catch (Exception ex) {
			log.error("Error generando trivia con OpenAI", ex);
			throw new IllegalStateException(messages.get("ai.generate.failed"));
		}
	}

	private String callOpenAi(String userPrompt, Locale locale, int questionCount) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("model", model);
		body.put("messages", List.of(
				Map.of("role", "system", "content", support.buildSystemPrompt(locale)),
				Map.of("role", "user", "content", userPrompt)
		));
		body.put("response_format", Map.of("type", "json_object"));
		body.put("temperature", temperature);
		body.put("max_tokens", support.outputTokenBudget(questionCount, maxCompletionTokens));

		try {
			String response = restClient.post()
					.contentType(MediaType.APPLICATION_JSON)
					.header("Authorization", "Bearer " + apiKey)
					.body(body)
					.retrieve()
					.body(String.class);

			if (response == null || response.isBlank()) {
				throw new IllegalStateException(messages.get("ai.empty.response"));
			}

			JsonNode root = objectMapper.readTree(response);
			JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
			if (contentNode.isMissingNode() || contentNode.asText().isBlank()) {
				throw new IllegalStateException(messages.get("ai.empty.content"));
			}
			return contentNode.asText();
		} catch (org.springframework.web.client.HttpClientErrorException ex) {
			log.error("Error HTTP llamando a OpenAI ({}): {}", model, ex.getResponseBodyAsString(), ex);
			String error = support.sanitizeError(support.extractErrorMessage(ex.getResponseBodyAsString()));
			throw new IllegalStateException(messages.get("ai.contact.error", error));
		} catch (RestClientException ex) {
			log.error("Error HTTP llamando a OpenAI ({})", model, ex);
			throw new IllegalStateException(messages.get("ai.contact.failed"));
		} catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			log.error("Error parseando respuesta de OpenAI ({})", model, ex);
			throw new IllegalStateException(messages.get("ai.invalid.response"));
		}
	}
}
