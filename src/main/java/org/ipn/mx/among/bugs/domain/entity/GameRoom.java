package org.ipn.mx.among.bugs.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.ipn.mx.among.bugs.domain.entity.enums.GameMode;
import org.ipn.mx.among.bugs.domain.entity.enums.RoomStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "game_rooms")
@Getter
@Setter
@NoArgsConstructor
public class GameRoom {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, unique = true, length = 6)
	private String code;

	@Column(nullable = false)
	private Long hostPlayerId;

	@Column(nullable = false)
	private Long triviaId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private GameMode mode;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private RoomStatus status;

	@Column(nullable = false)
	private int targetScore;

	@Column(nullable = false)
	private int teamScore;

	@Column(nullable = false)
	private int currentRound;

	@Column(nullable = false)
	private int maxPlayers;

	private Long traitorPlayerId;

	private Long ejectedPlayerId;

	@Column(length = 200)
	private String winnerMessage;

	/** Rondas jugadas desde la última votación (para frecuencia dinámica). */
	@Column(nullable = false)
	private int roundsSinceLastVote = 0;

	private Long roleRevealEndsAtMs;

	private Long ejectionRevealEndsAtMs;

	@Column(length = 50)
	private String lastEjectedUsername;

	private Boolean lastEjectionWasTraitor;

	private Boolean lastVoteSkipped;

	/** Deadline de la pregunta actual (epoch ms). */
	private Long roundDeadlineMs;

	/** Fin de la revelación de respuesta correcta (epoch ms). */
	private Long answerRevealEndsAtMs;

	/** Cuándo el traidor aparece como "respondió" (epoch ms). */
	private Long traitorFakeAnswerAtMs;

	/** Pregunta compartida de la ronda actual. */
	private Long currentQuestionId;

	@Column(nullable = false)
	private LocalDateTime createdAt;

	@OneToMany(mappedBy = "room", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
	private List<RoomPlayer> players = new ArrayList<>();

	public void addPlayer(RoomPlayer player) {
		players.add(player);
		player.setRoom(this);
	}
}
