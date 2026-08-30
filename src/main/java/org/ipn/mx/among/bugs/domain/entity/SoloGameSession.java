package org.ipn.mx.among.bugs.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.ipn.mx.among.bugs.domain.entity.enums.SessionStatus;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "solo_game_sessions")
@Getter
@Setter
@NoArgsConstructor
public class SoloGameSession {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, unique = true, length = 64)
	private String sessionToken;

	@Column(nullable = false)
	private Long playerId;

	@Column(nullable = false)
	private Long triviaId;

	@Column(nullable = false)
	private int currentQuestionIndex;

	@Column(nullable = false)
	private int correctAnswers;

	@Column(nullable = false)
	private int totalQuestions;

	@Column(nullable = false)
	private long elapsedSeconds;

	@Column(nullable = false)
	private LocalDateTime startedAt;

	@Column(nullable = false)
	private LocalDateTime questionStartedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private SessionStatus status;

	public static SoloGameSession create(Long playerId, Long triviaId, int totalQuestions) {
		SoloGameSession session = new SoloGameSession();
		session.sessionToken = UUID.randomUUID().toString();
		session.playerId = playerId;
		session.triviaId = triviaId;
		session.currentQuestionIndex = 0;
		session.correctAnswers = 0;
		session.totalQuestions = totalQuestions;
		session.elapsedSeconds = 0;
		session.startedAt = LocalDateTime.now();
		session.questionStartedAt = LocalDateTime.now();
		session.status = SessionStatus.ACTIVE;
		return session;
	}
}
