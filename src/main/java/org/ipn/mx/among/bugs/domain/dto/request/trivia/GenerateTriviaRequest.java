package org.ipn.mx.among.bugs.domain.dto.request.trivia;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record GenerateTriviaRequest(
		@NotBlank
		@Size(min = 5, max = 500)
		String prompt,
		@NotNull
		@Min(1)
		@Max(20)
		Integer questionCount,
		@NotNull
		Boolean isPublic
) {
}
