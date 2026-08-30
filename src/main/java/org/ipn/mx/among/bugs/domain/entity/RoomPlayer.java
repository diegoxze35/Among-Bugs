package org.ipn.mx.among.bugs.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.ipn.mx.among.bugs.domain.entity.enums.PlayerRole;
import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;

@Entity
@Table(name = "room_players", uniqueConstraints = {
		@UniqueConstraint(columnNames = {"room_id", "player_id"})
})
@Getter
@Setter
@NoArgsConstructor
public class RoomPlayer {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "room_id", nullable = false)
	private GameRoom room;

	@Column(nullable = false)
	private Long playerId;

	@Column(nullable = false, length = 25)
	private String username;

	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private PlayerRole role;

	@Column(nullable = false)
	private boolean alive = true;

	@Column(nullable = false)
	private int score;

	@Column(nullable = false)
	private int tricksUsedThisRound;

	@Column(nullable = false)
	private boolean answeredThisRound;

	private Long assignedQuestionId;

	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private TrickType activeTrickType;

	@Column(nullable = false)
	private boolean traitorUiMode;

	@Column(nullable = false, columnDefinition = "boolean default false")
	private boolean guest;

	public static RoomPlayer of(GameRoom room, Long playerId, String username) {
		return of(room, playerId, username, false);
	}

	public static RoomPlayer of(GameRoom room, Long playerId, String username, boolean guest) {
		RoomPlayer player = new RoomPlayer();
		player.room = room;
		player.playerId = playerId;
		player.username = username;
		player.alive = true;
		player.score = 0;
		player.tricksUsedThisRound = 0;
		player.answeredThisRound = false;
		player.traitorUiMode = false;
		player.guest = guest;
		return player;
	}
}
