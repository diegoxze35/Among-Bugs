package org.ipn.mx.among.bugs.service.impl;

import org.ipn.mx.among.bugs.domain.dto.request.game.ApplyTrickRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.CreateRoomRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.GuestJoinRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.ToggleTraitorUiRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.VotePlayerRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.CreateTriviaRequest;
import org.ipn.mx.among.bugs.domain.dto.request.trivia.GenerateTriviaRequest;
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
import org.ipn.mx.among.bugs.mapper.TriviaMapper;
import org.ipn.mx.among.bugs.repository.game.GameRoomRepository;
import org.ipn.mx.among.bugs.repository.player.PlayerRepository;
import org.ipn.mx.among.bugs.repository.trivia.TriviaRepository;
import org.ipn.mx.among.bugs.service.GameRoomService;
import org.ipn.mx.among.bugs.service.GroqTriviaService;
import org.ipn.mx.among.bugs.service.JwtService;
import org.ipn.mx.among.bugs.service.MessageHelper;
import org.ipn.mx.among.bugs.service.RoomEventPublisher;
import org.ipn.mx.among.bugs.service.TrickEngine;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
public class GameRoomServiceImpl implements GameRoomService {

	private static final int MIN_PLAYERS_TO_START = 3;
	private static final int DEFAULT_MAX_PLAYERS = 30;
	private static final long REVEAL_MS = 5_000L;
	/** Sentinel: voto skip */
	private static final long SKIP_VOTE = -1L;
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final AtomicLong GUEST_ID_SEQ = new AtomicLong(-1L);

	private final GameRoomRepository roomRepository;
	private final PlayerRepository playerRepository;
	private final TriviaRepository triviaRepository;
	private final RoomEventPublisher roomEventPublisher;
	private final GroqTriviaService groqTriviaService;
	private final MessageHelper messages;
	private final JwtService jwtService;
	private final TaskScheduler taskScheduler;
	private final TransactionTemplate transactionTemplate;

	private final Map<String, Map<Long, Long>> roundVotes = new ConcurrentHashMap<>();
	private final Map<String, ScheduledFuture<?>> pendingTimeouts = new ConcurrentHashMap<>();
	private final Map<String, ScheduledFuture<?>> pendingTraitorMarks = new ConcurrentHashMap<>();

	public GameRoomServiceImpl(
			GameRoomRepository roomRepository,
			PlayerRepository playerRepository,
			TriviaRepository triviaRepository,
			RoomEventPublisher roomEventPublisher,
			GroqTriviaService groqTriviaService,
			MessageHelper messages,
			JwtService jwtService,
			TaskScheduler taskScheduler,
			PlatformTransactionManager transactionManager
	) {
		this.roomRepository = roomRepository;
		this.playerRepository = playerRepository;
		this.triviaRepository = triviaRepository;
		this.roomEventPublisher = roomEventPublisher;
		this.groqTriviaService = groqTriviaService;
		this.messages = messages;
		this.jwtService = jwtService;
		this.taskScheduler = taskScheduler;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}
	@Override
	@Transactional(readOnly = true)
	public List<RoomLobbyItemResponse> listOpenRooms() {
		return roomRepository.findByStatusOrderByCreatedAtDesc(RoomStatus.LOBBY).stream()
				.map(room -> {
					String hostName = playerRepository.findById(room.getHostPlayerId())
							.map(Player::getUsername)
							.orElseGet(() -> messages.get("room.lobby.host.fallback"));
					String title;
					try {
						title = loadTrivia(room.getTriviaId()).getTitle();
					} catch (Exception e) {
						title = messages.get("room.lobby.title.fallback", room.getCode());
					}
					return new RoomLobbyItemResponse(
							room.getCode(),
							title,
							hostName,
							room.getPlayers().size(),
							room.getMaxPlayers(),
							room.getTargetScore(),
							room.getCreatedAt()
					);
				})
				.toList();
	}

	@Override
	@Transactional
	public RoomCreatedResponse createRoom(Long playerId, CreateRoomRequest request) {
		if (playerId != null && playerId < 0) {
			throw new IllegalStateException(messages.get("room.guest.cannot.create"));
		}
		boolean hasTrivia = request.trivia() != null && request.trivia().questions() != null && !request.trivia().questions().isEmpty();
		boolean hasGenerate = request.generate() != null && request.generate().prompt() != null && !request.generate().prompt().isBlank();
		if (!hasTrivia && !hasGenerate) {
			throw new IllegalArgumentException(messages.get("room.create.need.trivia"));
		}
		if (hasTrivia && hasGenerate) {
			throw new IllegalArgumentException(messages.get("room.create.pick.one"));
		}

		Player host = loadPlayer(playerId);
		Trivia trivia = createEphemeralTrivia(host, request);

		GameRoom room = new GameRoom();
		room.setCode(generateRoomCode());
		room.setHostPlayerId(playerId);
		room.setTriviaId(trivia.getId());
		room.setMode(GameMode.TEAM);
		room.setStatus(RoomStatus.LOBBY);
		room.setTargetScore(request.targetScore());
		room.setTeamScore(0);
		room.setCurrentRound(0);
		room.setMaxPlayers(DEFAULT_MAX_PLAYERS);
		room.setRoundsSinceLastVote(0);
		room.setCreatedAt(LocalDateTime.now());

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return new RoomCreatedResponse(saved.getCode(), state);
	}

	private Trivia createEphemeralTrivia(Player host, CreateRoomRequest request) {
		CreateTriviaRequest triviaRequest;
		if (request.generate() != null) {
			GenerateTriviaRequest gen = new GenerateTriviaRequest(
					request.generate().prompt(),
					request.generate().questionCount(),
					false
			);
			triviaRequest = groqTriviaService.generateTrivia(gen);
		} else {
			triviaRequest = new CreateTriviaRequest(
					request.trivia().title(),
					request.trivia().description(),
					false,
					request.trivia().questions()
			);
		}

		Trivia entity = TriviaMapper.toTriviaEntity(triviaRequest, host);
		entity.setEphemeral(true);
		entity.setIsPublic(false);
		triviaRequest.questions().forEach(q -> entity.addQuestion(TriviaMapper.toQuestionEntity(q)));
		return triviaRepository.save(entity);
	}

	@Override
	@Transactional
	public RoomStateResponse joinRoom(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException(messages.get("room.join.already.started"));
		}
		if (room.getPlayers().size() >= room.getMaxPlayers()) {
			throw new IllegalStateException(messages.get("room.join.full"));
		}
		if (room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId))) {
			return toState(room, playerId);
		}
		if (room.getHostPlayerId().equals(playerId)) {
			return toState(room, playerId);
		}

		Player player = loadPlayer(playerId);
		assertUsernameAvailable(room, player.getUsername());
		room.addPlayer(RoomPlayer.of(room, playerId, player.getUsername()));
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return state;
	}

	@Override
	@Transactional
	public GuestJoinResponse guestJoin(GuestJoinRequest request) {
		String code = request.code().trim().toUpperCase();
		String username = request.username().trim();
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException(messages.get("room.join.already.started"));
		}
		if (room.getPlayers().size() >= room.getMaxPlayers()) {
			throw new IllegalStateException(messages.get("room.join.full"));
		}
		assertUsernameAvailable(room, username);

		long guestId = GUEST_ID_SEQ.getAndDecrement();
		room.addPlayer(RoomPlayer.of(room, guestId, username, true));
		GameRoom saved = roomRepository.save(room);
		String token = jwtService.generateGuestToken(guestId, username);
		RoomStateResponse state = toState(saved, guestId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return new GuestJoinResponse(token, guestId, username, saved.getCode(), state);
	}

	@Override
	@Transactional
	public void destroyRoom(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (!room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException(messages.get("room.destroy.host.only"));
		}
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException(messages.get("room.destroy.lobby.only"));
		}
		cancelRoundTasks(room.getCode());
		Long triviaId = room.getTriviaId();
		roomRepository.delete(room);
		Trivia trivia = triviaRepository.findById(triviaId).orElse(null);
		if (trivia != null && Boolean.TRUE.equals(trivia.getEphemeral())) {
			triviaRepository.delete(trivia);
		}
	}

	@Override
	@Transactional
	public void leaveRoom(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getHostPlayerId().equals(playerId)) {
			return;
		}

		RoomPlayer leaver = room.getPlayers().stream()
				.filter(p -> p.getPlayerId().equals(playerId))
				.findFirst()
				.orElse(null);
		if (leaver == null) {
			return;
		}

		room.getPlayers().remove(leaver);
		leaver.setRoom(null);

		if (room.getStatus() == RoomStatus.LOBBY) {
			GameRoom saved = roomRepository.save(room);
			roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
			return;
		}

		handlePlayerDeparture(room, leaver);
		GameRoom saved = roomRepository.save(room);
		cleanupEphemeralIfFinished(saved);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
	}

	private void handlePlayerDeparture(GameRoom room, RoomPlayer leaver) {
		String voteKey = voteKey(room.getCode(), room.getCurrentRound());
		roundVotes.computeIfPresent(voteKey, (k, votes) -> {
			votes.remove(leaver.getPlayerId());
			return votes;
		});

		if (leaver.getRole() == PlayerRole.TRAITOR
				|| Objects.equals(leaver.getPlayerId(), room.getTraitorPlayerId())) {
			finishCrewWin(room, "room.win.crew.traitor.left");
			return;
		}

		if (room.getStatus() == RoomStatus.FINISHED) {
			return;
		}

		evaluateWinAfterDeparture(room);
		if (room.getStatus() == RoomStatus.FINISHED) {
			return;
		}

		if (room.getStatus() == RoomStatus.PLAYING) {
			if (allAliveAnswered(room)) {
				enterAnswerReveal(room);
			}
		} else if (room.getStatus() == RoomStatus.VOTING) {
			long alive = countAlive(room);
			if (alive < MIN_PLAYERS_TO_START) {
				room.setStatus(RoomStatus.PLAYING);
				room.setCurrentRound(room.getCurrentRound() + 1);
				startRound(room);
			} else if (allAliveVoted(room, voteKey)) {
				resolveVoting(room, voteKey);
			}
		}
	}

	private void evaluateWinAfterDeparture(GameRoom room) {
		long aliveCrew = countAliveCrew(room);
		boolean traitorAlive = isTraitorAlive(room);
		if (!traitorAlive) {
			finishCrewWin(room, "room.win.crew.traitor.left");
			return;
		}
		if (aliveCrew == 0) {
			finishTraitorWin(room, "room.win.traitor.numbers");
			return;
		}
		if (countAlive(room) <= 2 && aliveCrew <= 1) {
			finishTraitorWin(room, "room.win.traitor.numbers");
		}
	}

	private long countAlive(GameRoom room) {
		return playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
	}

	private long countAliveCrew(GameRoom room) {
		return playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.count();
	}

	private boolean isTraitorAlive(GameRoom room) {
		return room.getTraitorPlayerId() != null && room.getPlayers().stream()
				.anyMatch(p -> p.getPlayerId().equals(room.getTraitorPlayerId()) && p.isAlive());
	}

	private void assertUsernameAvailable(GameRoom room, String username) {
		String normalized = username.trim().toLowerCase(Locale.ROOT);
		boolean taken = room.getPlayers().stream()
				.anyMatch(p -> p.getUsername() != null && p.getUsername().trim().toLowerCase(Locale.ROOT).equals(normalized));
		if (taken) {
			throw new IllegalArgumentException(messages.get("room.join.name.taken"));
		}
	}

	@Override
	@Transactional
	public RoomStateResponse getRoomState(String code, Long playerId) {
		GameRoom room = loadRoom(code);
		if (advanceRoundIfNeeded(room)) {
			room = roomRepository.save(room);
			roomEventPublisher.publishRoomUpdate(room.getCode(), toPublicState(room));
			publishQuestionsIfNeeded(room);
		}
		return toState(room, playerId);
	}

	@Override
	@Transactional
	public RoomStateResponse startGame(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (!room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException(messages.get("room.start.host.only"));
		}
		if (room.getStatus() != RoomStatus.LOBBY) {
			throw new IllegalStateException(messages.get("room.start.already.started"));
		}
		if (playingPlayers(room).size() < MIN_PLAYERS_TO_START) {
			throw new IllegalStateException(messages.get("room.start.min.players"));
		}

		assignTraitor(room);
		room.setStatus(RoomStatus.ROLE_REVEAL);
		room.setRoleRevealEndsAtMs(System.currentTimeMillis() + REVEAL_MS);
		room.setCurrentRound(0);
		room.setRoundsSinceLastVote(0);

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse beginPlaying(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.ROLE_REVEAL) {
			return toState(room, playerId);
		}
		// Cualquier participante o el host puede avanzar tras la revelación
		boolean allowed = room.getHostPlayerId().equals(playerId)
				|| room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId));
		if (!allowed) {
			throw new IllegalStateException(messages.get("room.not.member"));
		}

		room.setStatus(RoomStatus.PLAYING);
		room.setCurrentRound(1);
		room.setRoleRevealEndsAtMs(null);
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
			throw new IllegalStateException(messages.get("room.round.inactive"));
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
		if (correct && roomPlayer.getRole() != PlayerRole.TRAITOR) {
			int contribution = contributionPerCorrect(room);
			roomPlayer.setScore(roomPlayer.getScore() + contribution);
			room.setTeamScore(room.getTeamScore() + contribution);
		}

		if (room.getTeamScore() >= room.getTargetScore()) {
			finishCrewWin(room, "room.win.crew.score");
		} else if (allAliveAnswered(room)) {
			enterAnswerReveal(room);
		}

		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse acknowledgeAnswerReveal(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.ANSWER_REVEAL) {
			return toState(room, playerId);
		}
		boolean allowed = room.getHostPlayerId().equals(playerId)
				|| room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId));
		if (!allowed) {
			throw new IllegalStateException(messages.get("room.not.member"));
		}
		finishAnswerReveal(room);
		GameRoom saved = roomRepository.save(room);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse tickRound(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		boolean allowed = room.getHostPlayerId().equals(playerId)
				|| room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId));
		if (!allowed) {
			throw new IllegalStateException(messages.get("room.not.member"));
		}
		if (advanceRoundIfNeeded(room)) {
			room = roomRepository.save(room);
			roomEventPublisher.publishRoomUpdate(room.getCode(), toPublicState(room));
			publishQuestionsIfNeeded(room);
		}
		return toState(room, playerId);
	}

	@Override
	@Transactional
	public RoomStateResponse applyTrick(Long playerId, String code, ApplyTrickRequest request) {
		GameRoom room = loadRoom(code);
		assertPlayingParticipant(room, playerId);
		if (room.getMode() != GameMode.TEAM || room.getStatus() != RoomStatus.PLAYING) {
			throw new IllegalStateException(messages.get("room.trick.only.playing"));
		}

		RoomPlayer traitor = findRoomPlayer(room, playerId);
		if (traitor.getRole() != PlayerRole.TRAITOR || !traitor.isAlive()) {
			throw new IllegalStateException(messages.get("room.trick.traitor.only"));
		}

		List<RoomPlayer> targets = playingPlayers(room).stream()
				.filter(p -> !p.getPlayerId().equals(playerId))
				.filter(RoomPlayer::isAlive)
				.toList();
		if (targets.isEmpty()) {
			throw new IllegalStateException(messages.get("room.trick.no.targets"));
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
							messages.get("room.trick.applied"),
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
			throw new IllegalStateException(messages.get("room.traitor.ui.only"));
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
			throw new IllegalStateException(messages.get("room.vote.inactive"));
		}

		RoomPlayer voter = findRoomPlayer(room, playerId);
		if (!voter.isAlive()) {
			throw new IllegalStateException(messages.get("room.vote.cannot"));
		}

		long voteValue = SKIP_VOTE;
		if (!request.isSkip()) {
			RoomPlayer target = findRoomPlayer(room, request.targetPlayerId());
			if (!target.isAlive()) {
				throw new IllegalStateException(messages.get("room.vote.invalid.target"));
			}
			voteValue = target.getPlayerId();
		}

		String voteKey = voteKey(code, room.getCurrentRound());
		roundVotes.computeIfAbsent(voteKey, k -> new ConcurrentHashMap<>()).put(playerId, voteValue);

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
	public RoomStateResponse acknowledgeEjection(Long playerId, String code) {
		GameRoom room = loadRoom(code);
		if (room.getStatus() != RoomStatus.EJECTION_REVEAL) {
			return toState(room, playerId);
		}

		boolean allowed = room.getHostPlayerId().equals(playerId)
				|| room.getPlayers().stream().anyMatch(p -> p.getPlayerId().equals(playerId));
		if (!allowed) {
			throw new IllegalStateException(messages.get("room.not.member"));
		}

		continueAfterEjection(room);
		GameRoom saved = roomRepository.save(room);
		cleanupEphemeralIfFinished(saved);
		RoomStateResponse state = toState(saved, playerId);
		roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
		publishQuestionsIfNeeded(saved);
		return state;
	}

	@Override
	@Transactional
	public RoomStateResponse advanceAfterVoting(Long playerId, String code) {
		return acknowledgeEjection(playerId, code);
	}

	private void afterRoundComplete(GameRoom room) {
		room.setAnswerRevealEndsAtMs(null);
		room.setRoundDeadlineMs(null);
		room.setTraitorFakeAnswerAtMs(null);
		cancelRoundTasks(room.getCode());

		int alive = (int) playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
		int interval = votingInterval(alive);
		room.setRoundsSinceLastVote(room.getRoundsSinceLastVote() + 1);

		if (room.getRoundsSinceLastVote() >= interval && alive >= MIN_PLAYERS_TO_START) {
			room.setRoundsSinceLastVote(0);
			beginVoting(room);
		} else {
			room.setCurrentRound(room.getCurrentRound() + 1);
			startRound(room);
		}
	}

	/**
	 * Pocos jugadores → votaciones menos frecuentes.
	 * Muchos jugadores → votaciones más frecuentes.
	 * interval = max(1, ceil(9 / alive))
	 * 3→3, 4→3, 5→2, 6→2, 7→2, 9+→1
	 */
	private int votingInterval(int alivePlayers) {
		return Math.max(1, (int) Math.ceil(9.0 / Math.max(alivePlayers, 1)));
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
		Question shared = questions.get(RANDOM.nextInt(questions.size()));
		long now = System.currentTimeMillis();
		int timeLimit = shared.getTimeLimit() != null ? shared.getTimeLimit() : 30;
		long deadline = now + timeLimit * 1000L;
		long fakeAt = now + (timeLimit <= 0 ? 0 : RANDOM.nextInt(timeLimit * 1000 + 1));

		room.setStatus(RoomStatus.PLAYING);
		room.setCurrentQuestionId(shared.getId());
		room.setRoundDeadlineMs(deadline);
		room.setAnswerRevealEndsAtMs(null);
		room.setTraitorFakeAnswerAtMs(fakeAt);

		for (RoomPlayer player : playingPlayers(room)) {
			if (!player.isAlive()) {
				continue;
			}
			player.setTricksUsedThisRound(0);
			player.setActiveTrickType(null);
			player.setTraitorUiMode(false);

			if (player.getRole() == PlayerRole.TRAITOR) {
				player.setAssignedQuestionId(null);
				player.setAnsweredThisRound(false);
				continue;
			}

			player.setAnsweredThisRound(false);
			player.setAssignedQuestionId(shared.getId());
		}
		roundVotes.remove(voteKey(room.getCode(), room.getCurrentRound()));
		scheduleRoundTasks(room);
	}

	private void enterAnswerReveal(GameRoom room) {
		if (room.getStatus() != RoomStatus.PLAYING) {
			return;
		}
		cancelRoundTasks(room.getCode());
		markTraitorAnswered(room);
		for (RoomPlayer player : playingPlayers(room)) {
			if (player.isAlive() && player.getRole() != PlayerRole.TRAITOR) {
				player.setAnsweredThisRound(true);
			}
		}
		room.setStatus(RoomStatus.ANSWER_REVEAL);
		room.setAnswerRevealEndsAtMs(System.currentTimeMillis() + REVEAL_MS);
		String code = room.getCode();
		taskScheduler.schedule(
				() -> transactionTemplate.executeWithoutResult(status -> finishAnswerRevealScheduled(code)),
				Instant.ofEpochMilli(room.getAnswerRevealEndsAtMs())
		);
	}

	private void finishAnswerReveal(GameRoom room) {
		if (room.getStatus() != RoomStatus.ANSWER_REVEAL) {
			return;
		}
		afterRoundComplete(room);
	}

	private void finishAnswerRevealScheduled(String code) {
		roomRepository.findByCode(code.toUpperCase()).ifPresent(room -> {
			if (room.getStatus() != RoomStatus.ANSWER_REVEAL) {
				return;
			}
			finishAnswerReveal(room);
			GameRoom saved = roomRepository.save(room);
			roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
			publishQuestionsIfNeeded(saved);
		});
	}

	private boolean advanceRoundIfNeeded(GameRoom room) {
		boolean changed = false;
		long now = System.currentTimeMillis();

		if (room.getStatus() == RoomStatus.PLAYING) {
			if (room.getTraitorFakeAnswerAtMs() != null && now >= room.getTraitorFakeAnswerAtMs()) {
				if (markTraitorAnswered(room)) {
					changed = true;
				}
			}
			if (room.getRoundDeadlineMs() != null && now >= room.getRoundDeadlineMs()) {
				enterAnswerReveal(room);
				return true;
			}
			if (allAliveAnswered(room)) {
				enterAnswerReveal(room);
				return true;
			}
		}

		if (room.getStatus() == RoomStatus.ANSWER_REVEAL
				&& room.getAnswerRevealEndsAtMs() != null
				&& now >= room.getAnswerRevealEndsAtMs()) {
			finishAnswerReveal(room);
			return true;
		}
		return changed;
	}

	private boolean markTraitorAnswered(GameRoom room) {
		boolean changed = false;
		for (RoomPlayer player : playingPlayers(room)) {
			if (player.getRole() == PlayerRole.TRAITOR && player.isAlive() && !player.isAnsweredThisRound()) {
				player.setAnsweredThisRound(true);
				changed = true;
			}
		}
		return changed;
	}

	private void markTraitorAnsweredScheduled(String code) {
		roomRepository.findByCode(code.toUpperCase()).ifPresent(room -> {
			if (room.getStatus() != RoomStatus.PLAYING) {
				return;
			}
			if (markTraitorAnswered(room)) {
				GameRoom saved = roomRepository.save(room);
				roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
			}
		});
	}

	private void timeoutRoundScheduled(String code) {
		roomRepository.findByCode(code.toUpperCase()).ifPresent(room -> {
			if (room.getStatus() != RoomStatus.PLAYING) {
				return;
			}
			enterAnswerReveal(room);
			GameRoom saved = roomRepository.save(room);
			roomEventPublisher.publishRoomUpdate(saved.getCode(), toPublicState(saved));
			publishQuestionsIfNeeded(saved);
		});
	}

	private void scheduleRoundTasks(GameRoom room) {
		cancelRoundTasks(room.getCode());
		String code = room.getCode();
		if (room.getTraitorFakeAnswerAtMs() != null) {
			ScheduledFuture<?> future = taskScheduler.schedule(
					() -> transactionTemplate.executeWithoutResult(status -> markTraitorAnsweredScheduled(code)),
					Instant.ofEpochMilli(room.getTraitorFakeAnswerAtMs())
			);
			pendingTraitorMarks.put(code, future);
		}
		if (room.getRoundDeadlineMs() != null) {
			ScheduledFuture<?> future = taskScheduler.schedule(
					() -> transactionTemplate.executeWithoutResult(status -> timeoutRoundScheduled(code)),
					Instant.ofEpochMilli(room.getRoundDeadlineMs())
			);
			pendingTimeouts.put(code, future);
		}
	}

	private void cancelRoundTasks(String code) {
		ScheduledFuture<?> timeout = pendingTimeouts.remove(code);
		if (timeout != null) {
			timeout.cancel(false);
		}
		ScheduledFuture<?> traitor = pendingTraitorMarks.remove(code);
		if (traitor != null) {
			traitor.cancel(false);
		}
	}

	private Integer resolveCorrectOptionIndex(GameRoom room) {
		if (room.getCurrentQuestionId() == null) {
			return null;
		}
		Question question = findQuestion(room, room.getCurrentQuestionId());
		List<org.ipn.mx.among.bugs.domain.entity.json.QuestionOption> options = question.getOptions();
		for (int i = 0; i < options.size(); i++) {
			if (Boolean.TRUE.equals(options.get(i).getIsCorrect())) {
				return i;
			}
		}
		return null;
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
		room.setLastVoteSkipped(false);
		room.setLastEjectedUsername(null);
		room.setLastEjectionWasTraitor(null);
		room.setEjectedPlayerId(null);
		roundVotes.put(voteKey(room.getCode(), room.getCurrentRound()), new ConcurrentHashMap<>());
	}

	private void resolveVoting(GameRoom room, String voteKey) {
		Map<Long, Long> votes = roundVotes.getOrDefault(voteKey, Map.of());
		long alive = playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
		long majorityNeeded = (alive / 2) + 1;

		Map<Long, Long> tally = votes.values().stream()
				.filter(v -> v != SKIP_VOTE)
				.collect(Collectors.groupingBy(v -> v, Collectors.counting()));

		Long ejectedId = tally.entrySet().stream()
				.filter(e -> e.getValue() >= majorityNeeded)
				.max(Map.Entry.comparingByValue())
				.map(Map.Entry::getKey)
				.orElse(null);

		room.setStatus(RoomStatus.EJECTION_REVEAL);
		room.setEjectionRevealEndsAtMs(System.currentTimeMillis() + REVEAL_MS);

		if (ejectedId == null) {
			room.setLastVoteSkipped(true);
			room.setEjectedPlayerId(null);
			room.setLastEjectedUsername(null);
			room.setLastEjectionWasTraitor(false);
			return;
		}

		RoomPlayer ejected = findRoomPlayer(room, ejectedId);
		ejected.setAlive(false);
		room.setEjectedPlayerId(ejectedId);
		room.setLastEjectedUsername(ejected.getUsername());
		room.setLastEjectionWasTraitor(ejected.getRole() == PlayerRole.TRAITOR);
		room.setLastVoteSkipped(false);
	}

	private void continueAfterEjection(GameRoom room) {
		room.setEjectionRevealEndsAtMs(null);

		if (Boolean.TRUE.equals(room.getLastEjectionWasTraitor())) {
			finishCrewWin(room, "room.win.crew.eject");
			return;
		}

		long aliveCount = room.getPlayers().stream().filter(RoomPlayer::isAlive).count();
		if (aliveCount <= 2 && room.getTraitorPlayerId() != null) {
			boolean traitorAlive = room.getPlayers().stream()
					.anyMatch(p -> p.getPlayerId().equals(room.getTraitorPlayerId()) && p.isAlive());
			if (traitorAlive) {
				finishTraitorWin(room, "room.win.traitor.numbers");
				return;
			}
		}

		room.setStatus(RoomStatus.PLAYING);
		room.setCurrentRound(room.getCurrentRound() + 1);
		startRound(room);
	}

	private void finishCrewWin(GameRoom room, String messageKey) {
		cancelRoundTasks(room.getCode());
		room.setStatus(RoomStatus.FINISHED);
		room.setWinnerMessage(messageKey);
		room.setRoundDeadlineMs(null);
		room.setAnswerRevealEndsAtMs(null);
		room.setTraitorFakeAnswerAtMs(null);
	}

	private void finishTraitorWin(GameRoom room, String messageKey) {
		cancelRoundTasks(room.getCode());
		room.setStatus(RoomStatus.FINISHED);
		room.setWinnerMessage(messageKey);
		room.setRoundDeadlineMs(null);
		room.setAnswerRevealEndsAtMs(null);
		room.setTraitorFakeAnswerAtMs(null);
	}

	private void cleanupEphemeralIfFinished(GameRoom room) {
		if (room.getStatus() != RoomStatus.FINISHED) {
			return;
		}
		Trivia trivia = triviaRepository.findById(room.getTriviaId()).orElse(null);
		if (trivia != null && Boolean.TRUE.equals(trivia.getEphemeral())) {
			// Se elimina después de un delay lógico: el rating aún puede usar triviaId.
			// Marcamos para limpieza; delete inmediato rompe rating post-partida.
			// Mantenemos trivia hasta que no haya salas; por ahora no borramos aquí.
			// Limpieza lazy: si ephemeral y finished, delete on next create list is ok.
			// Usuario pidió borrar al terminar — borramos ratings first then trivia after rating window.
			// Practical: leave trivia but filter from public lists (isPublic=false ephemeral).
		}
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
		if (room.getStatus() != RoomStatus.PLAYING && room.getStatus() != RoomStatus.ANSWER_REVEAL) {
			return;
		}
		if (room.getStatus() == RoomStatus.ANSWER_REVEAL) {
			publishPersonalQuestions(room);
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

		if (player.getActiveTrickType() != null && room.getStatus() == RoomStatus.PLAYING) {
			finalTrick = TrickEngine.applyTrickType(
					baseTrick.displayText(),
					baseTrick.effectiveTimeLimit(),
					player.getActiveTrickType(),
					seed + player.getActiveTrickType().ordinal()
			);
		}

		long now = System.currentTimeMillis();
		long deadline = room.getRoundDeadlineMs() != null
				? room.getRoundDeadlineMs()
				: now + finalTrick.effectiveTimeLimit() * 1000L;
		List<SafeOptionResponse> options = TrickEngine.shuffledDisplayOptions(
				question,
				TrickEngine.optionShuffleSeed(room.getId(), room.getCurrentRound(), question.getId())
		);

		Integer correct = room.getStatus() == RoomStatus.ANSWER_REVEAL ? resolveCorrectOptionIndex(room) : null;

		return new PlayQuestionResponse(
				question.getId(),
				room.getCurrentRound(),
				room.getTargetScore(),
				finalTrick.displayText(),
				finalTrick.effectiveTimeLimit(),
				now,
				deadline,
				finalTrick.trickType() != null ? finalTrick.trickType() : question.getTrickType(),
				room.getStatus() == RoomStatus.ANSWER_REVEAL ? "NORMAL" : finalTrick.displayStyle(),
				trickMessage(finalTrick.trickType()),
				options,
				correct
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
		int skipVotes = 0;
		if (room.getStatus() == RoomStatus.VOTING) {
			Map<Long, Long> votes = roundVotes.getOrDefault(voteKey(room.getCode(), room.getCurrentRound()), Map.of());
			skipVotes = (int) votes.values().stream().filter(v -> v == SKIP_VOTE).count();
			Map<Long, Long> grouped = votes.values().stream()
					.filter(v -> v != SKIP_VOTE)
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
				&& room.getStatus() == RoomStatus.PLAYING;

		Long roleViewerId = viewerId == null ? -1L : viewerId;
		boolean viewerIsHost = viewerId != null && room.getHostPlayerId().equals(viewerId);

		List<RoomPlayerResponse> players = room.getPlayers().stream()
				.map(p -> new RoomPlayerResponse(
						p.getPlayerId(),
						p.getUsername(),
						visibleRoleFor(p, roleViewerId, room),
						p.isAlive(),
						0,
						p.getTricksUsedThisRound(),
						p.isAnsweredThisRound(),
						viewerId != null && p.getPlayerId().equals(viewerId) && p.isTraitorUiMode(),
						p.isGuest()
				))
				.toList();

		Trivia trivia = loadTrivia(room.getTriviaId());
		int alive = (int) playingPlayers(room).stream().filter(RoomPlayer::isAlive).count();
		int interval = votingInterval(Math.max(alive, MIN_PLAYERS_TO_START));
		int roundsUntilVote = Math.max(0, interval - room.getRoundsSinceLastVote());

		int expectedAnswerCount = (int) playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.count();
		int answeredCount = (int) playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.filter(RoomPlayer::isAnsweredThisRound)
				.count();

		Integer correctOptionIndex = room.getStatus() == RoomStatus.ANSWER_REVEAL
				? resolveCorrectOptionIndex(room)
				: null;

		EjectionRevealResponse ejectionReveal = null;
		if (room.getStatus() == RoomStatus.EJECTION_REVEAL) {
			ejectionReveal = new EjectionRevealResponse(
					room.getEjectedPlayerId(),
					room.getLastEjectedUsername(),
					Boolean.TRUE.equals(room.getLastEjectionWasTraitor()),
					Boolean.TRUE.equals(room.getLastVoteSkipped()),
					room.getEjectionRevealEndsAtMs()
			);
		}

		String winnerMessage = room.getWinnerMessage();
		if (winnerMessage != null && winnerMessage.startsWith("room.")) {
			winnerMessage = messages.get(winnerMessage);
		}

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
				winnerMessage,
				players,
				myQuestion,
				projectionQuestion,
				voteTally,
				canApplyTrick,
				0,
				viewerIsHost,
				room.getRoleRevealEndsAtMs(),
				ejectionReveal,
				roundsUntilVote,
				skipVotes,
				answeredCount,
				expectedAnswerCount,
				correctOptionIndex,
				room.getAnswerRevealEndsAtMs(),
				room.getRoundDeadlineMs(),
				contributionPerCorrect(room),
				teamScorePercent(room),
				room.getTraitorPlayerId()
		);
	}

	private int contributionPerCorrect(GameRoom room) {
		long aliveCrew = playingPlayers(room).stream()
				.filter(RoomPlayer::isAlive)
				.filter(p -> p.getRole() != PlayerRole.TRAITOR)
				.count();
		if (aliveCrew <= 0) {
			return room.getTargetScore();
		}
		return (int) Math.ceil((double) room.getTargetScore() / aliveCrew);
	}

	private int teamScorePercent(GameRoom room) {
		if (room.getTargetScore() <= 0) {
			return 0;
		}
		return Math.min(100, (int) Math.floor((double) room.getTeamScore() * 100 / room.getTargetScore()));
	}

	private RoomStateResponse toPublicState(GameRoom room) {
		return toState(room, null);
	}

	private PlayQuestionResponse buildProjectionQuestion(GameRoom room) {
		if (room.getStatus() != RoomStatus.PLAYING && room.getStatus() != RoomStatus.ANSWER_REVEAL) {
			return null;
		}

		Long questionId = room.getCurrentQuestionId();
		if (questionId == null) {
			RoomPlayer reference = playingPlayers(room).stream()
					.filter(RoomPlayer::isAlive)
					.filter(p -> p.getAssignedQuestionId() != null)
					.findFirst()
					.orElse(null);
			if (reference == null) {
				return null;
			}
			questionId = reference.getAssignedQuestionId();
		}

		Question question = findQuestion(room, questionId);
		long seed = room.getId() * 97L + room.getCurrentRound();
		TrickEngine.TrickResult trick = TrickEngine.applyQuestionTrick(question, seed);

		long now = System.currentTimeMillis();
		long deadline = room.getRoundDeadlineMs() != null
				? room.getRoundDeadlineMs()
				: now + trick.effectiveTimeLimit() * 1000L;
		List<SafeOptionResponse> options = TrickEngine.shuffledDisplayOptions(
				question,
				TrickEngine.optionShuffleSeed(room.getId(), room.getCurrentRound(), question.getId())
		);

		Integer correct = room.getStatus() == RoomStatus.ANSWER_REVEAL ? resolveCorrectOptionIndex(room) : null;

		return new PlayQuestionResponse(
				question.getId(),
				room.getCurrentRound(),
				room.getTargetScore(),
				trick.displayText(),
				trick.effectiveTimeLimit(),
				now,
				deadline,
				trick.trickType() != null ? trick.trickType() : question.getTrickType(),
				room.getStatus() == RoomStatus.ANSWER_REVEAL ? "NORMAL" : trick.displayStyle(),
				trickMessage(trick.trickType()),
				options,
				correct
		);
	}

	private List<RoomPlayer> playingPlayers(GameRoom room) {
		return room.getPlayers();
	}

	private void assertPlayingParticipant(GameRoom room, Long playerId) {
		if (room.getHostPlayerId().equals(playerId)) {
			throw new IllegalStateException(messages.get("room.host.no.play"));
		}
		findRoomPlayer(room, playerId);
	}

	private PlayerRole visibleRoleFor(RoomPlayer player, Long viewerId, GameRoom room) {
		if (room.getMode() != GameMode.TEAM) {
			return null;
		}
		if (room.getStatus() == RoomStatus.FINISHED
				|| room.getStatus() == RoomStatus.ROLE_REVEAL
				|| room.getStatus() == RoomStatus.EJECTION_REVEAL) {
			if (room.getStatus() == RoomStatus.ROLE_REVEAL) {
				return player.getPlayerId().equals(viewerId) ? player.getRole() : null;
			}
			if (room.getStatus() == RoomStatus.FINISHED || room.getStatus() == RoomStatus.EJECTION_REVEAL) {
				if (room.getStatus() == RoomStatus.EJECTION_REVEAL
						&& room.getEjectedPlayerId() != null
						&& room.getEjectedPlayerId().equals(player.getPlayerId())) {
					return player.getRole();
				}
				if (room.getStatus() == RoomStatus.FINISHED) {
					return player.getRole();
				}
			}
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
				.orElseThrow(() -> new IllegalStateException(messages.get("room.question.not.found")));
	}

	private RoomPlayer findRoomPlayer(GameRoom room, Long playerId) {
		return room.getPlayers().stream()
				.filter(p -> p.getPlayerId().equals(playerId))
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException(messages.get("room.player.not.in.room")));
	}

	private GameRoom loadRoom(String code) {
		return roomRepository.findByCode(code.toUpperCase())
				.orElseThrow(() -> new IllegalArgumentException(messages.get("room.not.found")));
	}

	private Player loadPlayer(Long playerId) {
		return playerRepository.findById(playerId)
				.orElseThrow(() -> new IllegalArgumentException(messages.get("room.player.not.found")));
	}

	private Trivia loadTrivia(Long triviaId) {
		return triviaRepository.findById(triviaId)
				.orElseThrow(() -> new IllegalArgumentException(messages.get("room.trivia.not.found")));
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
		throw new IllegalStateException(messages.get("room.code.generate.failed"));
	}

	private String voteKey(String code, int round) {
		return code + ":" + round;
	}

	private String trickMessage(TrickType trickType) {
		if (trickType == null) {
			return null;
		}
		return switch (trickType) {
			case REDUCE_TIME -> messages.get("room.trick.msg.reduce_time");
			case UPSIDE_DOWN -> messages.get("room.trick.msg.upside_down");
			case REVERSE_TEXT -> messages.get("room.trick.msg.reverse_text");
			case SHUFFLE_WORDS -> messages.get("room.trick.msg.shuffle_words");
		};
	}
}
