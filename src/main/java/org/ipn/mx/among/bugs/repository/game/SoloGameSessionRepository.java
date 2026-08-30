package org.ipn.mx.among.bugs.repository.game;

import org.ipn.mx.among.bugs.domain.entity.SoloGameSession;
import org.ipn.mx.among.bugs.domain.entity.enums.SessionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SoloGameSessionRepository extends JpaRepository<SoloGameSession, Long> {

	Optional<SoloGameSession> findBySessionTokenAndStatus(String sessionToken, SessionStatus status);

	Optional<SoloGameSession> findBySessionTokenAndPlayerIdAndStatus(
			String sessionToken, Long playerId, SessionStatus status
	);
}
