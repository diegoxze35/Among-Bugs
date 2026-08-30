package org.ipn.mx.among.bugs.domain.dto.request.game;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GuestJoinRequest(
		@NotBlank @Size(min = 4, max = 6) String code,
		@NotBlank @Size(min = 2, max = 25) String username
) {
}
