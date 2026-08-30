package org.ipn.mx.among.bugs.service.impl;

import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.request.game.ApplyTrickRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.CreateRoomRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.ToggleTraitorUiRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.VotePlayerRequest;
import org.ipn.mx.among.bugs.domain.dto.response.game.*;
import org.ipn.mx.among.bugs.domain.entity.GameRoom;
import org.ipn.mx.among.bugs.domain.entity.Player;
import org.ipn.mx.among.bugs.domain.entity.Question;
import org.ipn.mx.among.bugs.domain.entity.RoomPlayer;
import org.ipn.mx.among.bugs.domain.entity.Trivia;
import org.ipn.mx.among.bugs.domain.entity.enums.GameMode;
import org.ipn.mx.among.bugs.domain.entity.enums.PlayerRole;
import org.ipn.mx.among.bugs.domain.entity.enums.RoomStatus;
import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;
import org.ipn.mx.among.bugs.domain.entity.json.QuestionOption;
import org.ipn.mx.among.bugs.repository.game.GameRoomRepository;
import org.ipn.mx.among.bugs.repository.player.PlayerRepository;
import org.ipn.mx.among.bugs.repository.trivia.TriviaRepository;
import org.ipn.mx.among.bugs.service.GameRoomService;
import org.ipn.mx.among.bugs.service.RoomEventPublisher;
import org.ipn.mx.among.bugs.service.TrickEngine;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class GameRoomServiceImpl implements GameRoomService {

	private static final int MAX_TRICKS_PER_ROUND = 3;
	private static final int MIN_PLAYERS_TO_START = 3;
	private static final int DEFAULT_MAX_PLAYERS = 30;
	private static final SecureRandom RANDOM = new SecureRandom();

	private final GameRoomRepository roomRepository;
	private final PlayerRepository playerRepository;
	private final TriviaRepository triviaRepository;
	private final RoomEventPublisher roomEventPublisher;

	private final Map<String, Map<Long, Long>> roundVotes = new ConcurrentHashMap<>();

	@Override
	@Transactional
	public RoomCreatedResponse createRoom(Long playerId, CreateRoomRequest request) {
		loadPlayer(playerId);
		Trivia trivia = loadTrivia(request.triviaId());

		GameRoom room = new GameRoom();
		room.setCode(generateRoomCode());
		room.setHostPlayerId(playerId);
		room.setTriviaId(trivia.getId());
		room.setMode(request.mode());
		room.setStatus(RoomStatus.LOBBY);
		room.setTargetScore(request.targetScore());
		room.setTeamScore(0);
		room.setCurrentRound(0);
		room.setMaxPlayers(DEFAULT_MAX_PLAYERS);
		room.setCreatedAt(LocalDateTime.now());

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return new RoomCreatedResponse(saved.getCode(), state);
	}

	@Override
	@Transactional
	public RoomStateResponse joinRoom(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException("La sala ya inició la partida");
		}
		if (room.getPlayers().size() >= room.getMaxPlayers()) {
			throw new IllegalStateException("La sala está llena");
		}
		if (room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId))) {
			return toState(room, playerId);
		}
		if (room.getHostPlayerId().equals(playerId)) {
			return toState(room, playerId);
		}

		Player player = loadPlayer(playerId);
		room.addPlayer(RoomPlayer.of(room, playerId, player.getUsername()));
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return state;
	}

	@Override
	@Transactional(readOnly = true)
	public RoomStateResponse getRoomState(String code, Long playerId) {
		return toState(loadRoom(code), playerId);
	}

	@Override
	@Transactional
	public RoomStateResponse startGame(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (!room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException("Solo el anfitrión puede iniciar");
		}
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException("La partida ya comenzó");
		}
		if (playingPlayers(room).size() < MIN_PLAYERS_TO_START) {
			throw new IllegalStateException("Se necesitan al menos 3 jugadores conectados");
		}

		if (room.getMode() == GameMode.TEAM) {
			assignTraitor(room);
		}

		room.setStatus(RoomStatus.PLAYING);
		room.setCurrentRound(1);
		startRound(room);
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishPersonalQuestions(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse submitAnswer(Long playerId, String code, int optionIndex) {
		GameRoom room = loadRoom(code);
		assertPlayingParticipant(room, playerId);
		if (room.getStatus() != RoomStatus.PLAYING) {
			throw new IllegalStateException("No hay ronda activa");
		}

		RoomPlayer roomPlayer = findRoomPlayer(room, playerId);
		if (!roomPlayer.isAlive() || roomPlayer.isAnsweredThisRound()) {
			return toState(room, playerId);
		}

		Question question = findQuestion(room, roomPlayer.getAssignedQuestionId());
		boolean correct = optionIndex >= 0
				&& optionIndex < question.getOptions().size()
				&& question.getOptions().get(optionIndex).getIsCorrect();

		roomPlayer.setAnsweredThisRound(true);
		if (correct) {
			roomPlayer.setScore(roomPlayer.getScore() + 1);
			room.setTeamScore(room.getTeamScore() + 1);
		}

		if (room.getTeamScore() >= room.getTargetScore()) {
			room.setStatus(RoomStatus.FINISHED);
			room.setWinnerMessage("¡Tripulación gana! Meta de puntos alcanzada.");
		} else if (allAliveAnswered(room)) {
			if (room.getMode() == GameMode.TEAM) {
				beginVoting(room);
			} else {
				room.setCurrentRound(room.getCurrentRound() + 1);
				startRound(room);
			}
		}

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse applyTrick(Long playerId, String code, ApplyTrickRequest request) {
		GameRoom room = loadRoom(code);
		assertPlayingParticipant(room, playerId);
		if (room.getMode() != GameMode.TEAM || room.getStatus() != RoomStatus.PLAYING) {
			throw new IllegalStateException("Las trampas solo aplican en modo equipos durante una ronda");
		}

		RoomPlayer traitor = findRoomPlayer(room, playerId);
		if (traitor.getRole() != PlayerRole.TRAITOR || !traitor.isAlive()) {
			throw new IllegalStateException("Solo el traidor puede aplicar trampas");
		}
		if (traitor.getTricksUsedThisRound() >= MAX_TRICKS_PER_ROUND) {
			throw new IllegalStateException("Ya usaste las 3 trampas de esta ronda");
		}

		List<RoomPlayer> targets = playingPlayers(room).stream()
				.filter(p -> !p.getPlayerId().equals(playerId))
				.filter(RoomPlayer::isAlive)
				.toList();
		if (targets.isEmpty()) {
			throw new IllegalStateException("No hay jugadores a los que aplicar la trampa");
		}

		for (RoomPlayer target : targets) {
			target.setActiveTrickType(request.trickType());
		}
		traitor.setTricksUsedThisRound(traitor.getTricksUsedThisRound() + 1);

		GameRoom saved = roomRepository.save(room);
		for (RoomPlayer target : targets) {
			PlayQuestionResponse updatedQuestion = buildPlayerQuestion(saved, target);
			roomEventPublisher.publishTrickApplied(
					new TrickAppliedEvent(
							code,
							playerId,
							target.getPlayerId(),
							request.trickType(),
							"Trampa global aplicada por el traidor",
							updatedQuestion
					)
			);
			roomEventPublisher.publishPersonalQuestion(saved.getCode(), target.getPlayerId(), updatedQuestion);
		}
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse toggleTraitorUi(Long playerId, String code, ToggleTraitorUiRequest request) {
		GameRoom room = loadRoom(code);
		assertPlayingParticipant(room, playerId);
		RoomPlayer player = findRoomPlayer(room, playerId);
		if (player.getRole() != PlayerRole.TRAITOR) {
			throw new IllegalStateException("Solo el traidor puede cambiar de interfaz");
		}
		player.setTraitorUiMode(request.traitorUiMode());
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse submitVote(Long playerId, String code, VotePlayerRequest request) {
		GameRoom room = loadRoom(code);
		assertPlayingParticipant(room, playerId);
		if (room.getStatus() != RoomStatus.VOTING) {
			throw new IllegalStateException("No hay votación activa");
		}

		RoomPlayer voter = findRoomPlayer(room, playerId);
		if (!voter.isAlive()) {
			throw new IllegalStateException("No puedes votar");
		}

		RoomPlayer target = findRoomPlayer(room, request.targetPlayerId());
		if (!target.isAlive()) {
			throw new IllegalStateException("Objetivo inválido");
		}

		String voteKey = voteKey(code, room.getCurrentRound());
		roundVotes.computeIfAbsent(voteKey, k -> new ConcurrentHashMap<>()).put(playerId, target.getPlayerId());

		if (allAliveVoted(room, voteKey)) {
			resolveVoting(room, voteKey);
		}

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse advanceAfterVoting(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (!room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException("Solo el anfitrión puede continuar");
		}
		if (room.getStatus() != RoomStatus.PLAYING || room.getCurrentRound() == 0) {
			throw new IllegalStateException("No hay siguiente ronda disponible");
		}

		startRound(room);
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishPersonalQuestions(saved);
		return state;
	}

	private void assignTraitor(GameRoom room) {
		List<RoomPlayer> candidates = playingPlayers(room);
		RoomPlayer traitor = candidates.get(RANDOM.nextInt(candidates.size()));
		traitor.setRole(PlayerRole.TRAITOR);
		room.setTraitorPlayerId(traitor.getPlayerId());
		candidates.stream()
				.filter(p -> !p.getPlayerId().equals(traitor.getPlayerId()))
				.forEach(p -> p.setRole(PlayerRole.CREWMATE));
	}

	private void startRound(GameRoom room) {
		List<Question> questions = sortedQuestions(loadTrivia(room.getTriviaId()));
		for (RoomPlayer player : playingPlayers(room)) {
			if (!player.isAlive()) {
				continue;
			}
			player.setTricksUsedThisRound(0);
			player.setActiveTrickType(null);
			player.setTraitorUiMode(false);

			if (player.getRole() == PlayerRole.TRAITOR) {
				player.setAssignedQuestionId(null);
				player.setAnsweredThisRound(true);
				continue;
			}

			player.setAnsweredThisRound(false);
			Question assigned = questions.get(RANDOM.nextInt(questions.size()));
			player.setAssignedQuestionId(assigned.getId());
		}
		roundVotes.remove(voteKey(room.getCode(), room.getCurrentRound()));
	}

	private void beginVoting(GameRoom room) {
		long alivePlayers = playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
		if (alivePlayers < MIN_PLAYERS_TO_START) {
			room.setStatus(RoomStatus.PLAYING);
			room.setCurrentRound(room.getCurrentRound() + 1);
			startRound(room);
			return;
		}
		room.setStatus(RoomStatus.VOTING);
		roundVotes.put(voteKey(room.getCode(), room.getCurrentRound()), new ConcurrentHashMap<>());
	}

	private void resolveVoting(GameRoom room, String voteKey) {
		Map<Long, Long> votes = roundVotes.getOrDefault(voteKey, Map.of());
		Map<Long, Long> tally = votes.values().stream()
				.collect(Collectors.groupingBy(v -> v, Collectors.counting()));

		Long ejectedId = tally.entrySet().stream()
				.max(Map.Entry.comparingByValue())
				.map(Map.Entry::getKey)
				.orElse(null);

		if (ejectedId != null) {
			RoomPlayer ejected = findRoomPlayer(room, ejectedId);
			ejected.setAlive(false);
			room.setEjectedPlayerId(ejectedId);

			if (room.getMode() == GameMode.TEAM && ejected.getRole() == PlayerRole.TRAITOR) {
				room.setStatus(RoomStatus.FINISHED);
				room.setWinnerMessage("¡Tripulación gana! Expulsaron al traidor.");
				return;
			}
		}

		long aliveCount = room.getPlayers().stream().filter(RoomPlayer::isAlive).count();
		if (room.getMode() == GameMode.TEAM && aliveCount <= 2 && room.getTraitorPlayerId() != null) {
			boolean traitorAlive = room.getPlayers().stream()
					.anyMatch(p -> p.getPlayerId().equals(room.getTraitorPlayerId()) && p.isAlive());
			if (traitorAlive) {
				room.setStatus(RoomStatus.FINISHED);
				room.setWinnerMessage("¡El traidor gana! Quedó en minoría numérica.");
				return;
			}
		}

		room.setStatus(RoomStatus.PLAYING);
		room.setCurrentRound(room.getCurrentRound() + 1);
		startRound(room);
	}

	private boolean allAliveAnswered(GameRoom room) {
		return playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.allMatch(RoomPlayer::isAnsweredThisRound);
	}

	private boolean allAliveVoted(GameRoom room, String voteKey) {
		Map<Long, Long> votes = roundVotes.getOrDefault(voteKey, Map.of());
		long alive = playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
		return votes.size() >= alive;
	}

	private void publishPersonalQuestions(GameRoom room) {
		for (RoomPlayer player : playingPlayers(room)) {
			if (!player.isAlive() || player.getRole() == PlayerRole.TRAITOR) {
				continue;
			}
			PlayQuestionResponse question = buildPlayerQuestion(room, player);
			roomEventPublisher.publishPersonalQuestion(room.getCode(), player.getPlayerId(), question);
		}
	}

	private void publishQuestionsIfNeeded(GameRoom room) {
		if (room.getStatus() != RoomStatus.PLAYING) {
			return;
		}
		boolean pendingQuestions = playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.anyMatch(p -> !p.isAnsweredThisRound() && p.getAssignedQuestionId() != null);
		if (pendingQuestions) {
			publishPersonalQuestions(room);
		}
	}

	private PlayQuestionResponse buildPlayerQuestion(GameRoom room, RoomPlayer player) {
		Question question = findQuestion(room, player.getAssignedQuestionId());
		long seed = room.getId() * 97L + player.getPlayerId() * 13L + room.getCurrentRound();

		TrickEngine.TrickResult baseTrick = TrickEngine.applyQuestionTrick(question, seed);
		TrickEngine.TrickResult finalTrick = baseTrick;

		if (player.getActiveTrickType() != null) {
			finalTrick = TrickEngine.applyTrickType(
					baseTrick.displayText(),
					baseTrick.effectiveTimeLimit(),
					player.getActiveTrickType(),
					seed + player.getActiveTrickType().ordinal()
			);
		}

		long now = System.currentTimeMillis();
		List<SafeOptionResponse> options = new ArrayList<>();
		for (int i = 0; i < question.getOptions().size(); i++) {
			options.add(new SafeOptionResponse(question.getOptions().get(i).getText(), i));
		}

		return new PlayQuestionResponse(
				question.getId(),
				room.getCurrentRound(),
				room.getTargetScore(),
				finalTrick.displayText(),
				finalTrick.effectiveTimeLimit(),
				now,
				now + finalTrick.effectiveTimeLimit() * 1000L,
				finalTrick.trickType() != null ? finalTrick.trickType() : question.getTrickType(),
				finalTrick.displayStyle(),
				trickMessage(finalTrick.trickType()),
				options
		);
	}

	private RoomStateResponse toState(GameRoom room, Long viewerId) {
		RoomPlayer viewer = viewerId == null ? null : room.getPlayers().stream()
				.filter(p -> p.getPlayerId().equals(viewerId))
				.findFirst()
				.orElse(null);

		PlayQuestionResponse myQuestion = null;
		if (viewer != null
				&& viewer.getRole() != PlayerRole.TRAITOR
				&& viewer.isAlive()
				&& room.getStatus() == RoomStatus.PLAYING
				&& viewer.getAssignedQuestionId() != null
				&& !viewer.isAnsweredThisRound()) {
			myQuestion = buildPlayerQuestion(room, viewer);
		}

		PlayQuestionResponse projectionQuestion = buildProjectionQuestion(room);

		List<VoteTallyResponse> voteTally = List.of();
		if (room.getStatus() == RoomStatus.VOTING) {
			Map<Long, Long> votes = roundVotes.getOrDefault(voteKey(room.getCode(), room.getCurrentRound()), Map.of());
			Map<Long, Long> grouped = votes.values().stream()
					.collect(Collectors.groupingBy(v -> v, Collectors.counting()));
			voteTally = room.getPlayers().stream()
					.filter(RoomPlayer::isAlive)
					.map(p -> new VoteTallyResponse(
							p.getPlayerId(),
							p.getUsername(),
							grouped.getOrDefault(p.getPlayerId(), 0L).intValue()
					))
					.toList();
		}

		boolean canApplyTrick = viewer != null
				&& viewer.getRole() == PlayerRole.TRAITOR
				&& viewer.isAlive()
				&& room.getStatus() == RoomStatus.PLAYING
				&& viewer.getTricksUsedThisRound() < MAX_TRICKS_PER_ROUND;

		int tricksRemaining = viewer == null
				? 0
				: Math.max(0, MAX_TRICKS_PER_ROUND - viewer.getTricksUsedThisRound());

		Long roleViewerId = viewerId == null ? -1L : viewerId;

		List<RoomPlayerResponse> players = room.getPlayers().stream()
				.map(p -> new RoomPlayerResponse(
						p.getPlayerId(),
						p.getUsername(),
						visibleRoleFor(p, roleViewerId, room),
						p.isAlive(),
						p.getScore(),
						p.getTricksUsedThisRound(),
						p.isAnsweredThisRound(),
						viewerId != null && p.getPlayerId().equals(viewerId) && p.isTraitorUiMode()
				))
				.toList();

		Trivia trivia = loadTrivia(room.getTriviaId());

		return new RoomStateResponse(
				room.getCode(),
				room.getHostPlayerId(),
				room.getTriviaId(),
				trivia.getTitle(),
				room.getMode(),
				room.getStatus(),
				room.getTargetScore(),
				room.getTeamScore(),
				room.getCurrentRound(),
				room.getMaxPlayers(),
				room.getWinnerMessage(),
				players,
				myQuestion,
				projectionQuestion,
				voteTally,
				canApplyTrick,
				tricksRemaining,
				viewerId != null && room.getHostPlayerId().equals(viewerId)
		);
	}

	private RoomStateResponse toPublicState(GameRoom room) {
		return toState(room, null);
	}

	private PlayQuestionResponse buildProjectionQuestion(GameRoom room) {
		if (room.getStatus() != RoomStatus.PLAYING) {
			return null;
		}

		RoomPlayer reference = playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getAssignedQuestionId() != null)
				.findFirst()
				.orElse(null);
		if (reference == null) {
			return null;
		}

		Question question = findQuestion(room, reference.getAssignedQuestionId());
		long seed = room.getId() * 97L + room.getCurrentRound();
		TrickEngine.TrickResult trick = TrickEngine.applyQuestionTrick(question, seed);

		long now = System.currentTimeMillis();
		List<SafeOptionResponse> options = new ArrayList<>();
		for (int i = 0; i < question.getOptions().size(); i++) {
			options.add(new SafeOptionResponse(question.getOptions().get(i).getText(), i));
		}

		return new PlayQuestionResponse(
				question.getId(),
				room.getCurrentRound(),
				room.getTargetScore(),
				trick.displayText(),
				trick.effectiveTimeLimit(),
				now,
				now + trick.effectiveTimeLimit() * 1000L,
				trick.trickType() != null ? trick.trickType() : question.getTrickType(),
				trick.displayStyle(),
				trickMessage(trick.trickType()),
				options
		);
	}

	private List<RoomPlayer> playingPlayers(GameRoom room) {
		return room.getPlayers();
	}

	private void assertPlayingParticipant(GameRoom room, Long playerId) {
		if (room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException("El anfitrion no participa en la partida");
		}
		findRoomPlayer(room, playerId);
	}

	private PlayerRole visibleRoleFor(RoomPlayer player, Long viewerId, GameRoom room) {
		if (room.getMode() != GameMode.TEAM) {
			return null;
		}
		if (room.getStatus() == RoomStatus.FINISHED) {
			return player.getRole();
		}
		if (player.getPlayerId().equals(viewerId)) {
			return player.getRole();
		}
		return null;
	}

	private Question findQuestion(GameRoom room, Long questionId) {
		return loadTrivia(room.getTriviaId()).getQuestions().stream()
				.filter(q -> q.getId().equals(questionId))
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("Pregunta no encontrada"));
	}

	private RoomPlayer findRoomPlayer(GameRoom room, Long playerId) {
		return room.getPlayers().stream()
				.filter(p -> p.getPlayerId().equals(playerId))
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Jugador no está en la sala"));
	}

	private GameRoom loadRoom(String code) {
		return roomRepository.findByCode(code.toUpperCase())
				.orElseThrow(() -> new IllegalArgumentException("Sala no encontrada"));
	}

	private Player loadPlayer(Long playerId) {
		return playerRepository.findById(playerId)
				.orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado"));
	}

	private Trivia loadTrivia(Long triviaId) {
		return triviaRepository.findById(triviaId)
				.orElseThrow(() -> new IllegalArgumentException("Trivia no encontrada"));
	}

	private List<Question> sortedQuestions(Trivia trivia) {
		return trivia.getQuestions().stream()
				.sorted(Comparator.comparing(Question::getId))
				.toList();
	}

	private String generateRoomCode() {
		final String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
		for (int attempt = 0; attempt < 20; attempt++) {
			StringBuilder code = new StringBuilder();
			for (int i = 0; i < 6; i++) {
				code.append(chars.charAt(RANDOM.nextInt(chars.length())));
			}
			if (!roomRepository.existsByCode(code.toString())) {
				return code.toString();
			}
		}
		throw new IllegalStateException("No se pudo generar código de sala");
	}

	private String voteKey(String code, int round) {
		return code + ":" + round;
	}

	private String trickMessage(TrickType trickType) {
		if (trickType == null) {
			return null;
		}
		return switch (trickType) {
			case REDUCE_TIME -> "El tiempo se ha reducido a la mitad";
			case UPSIDE_DOWN -> "El texto está al revés";
			case REVERSE_TEXT -> "El texto está invertido";
			case SHUFFLE_WORDS -> "Las palabras están mezcladas";
		};
	}
}
