package org.ipn.mx.among.bugs.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.request.game.*;
import org.ipn.mx.among.bugs.domain.dto.response.game.GuestJoinResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomCreatedResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomLobbyItemResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomStateResponse;
import org.ipn.mx.among.bugs.service.GameRoomService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/rooms")
@RequiredArgsConstructor
public class GameRoomController {

	private final GameRoomService gameRoomService;

	@GetMapping
	public List<RoomLobbyItemResponse> listOpenRooms() {
		return gameRoomService.listOpenRooms();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public RoomCreatedResponse createRoom(
			@Valid @RequestBody CreateRoomRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.createRoom(playerId, request);
	}

	@PostMapping("/join")
	public RoomStateResponse joinRoom(
			@Valid @RequestBody JoinRoomRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.joinRoom(playerId, request.code());
	}

	@PostMapping("/guest-join")
	public GuestJoinResponse guestJoin(@Valid @RequestBody GuestJoinRequest request) {
		return gameRoomService.guestJoin(request);
	}

	@DeleteMapping("/{code}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void destroyRoom(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		gameRoomService.destroyRoom(playerId, code);
	}

	@PostMapping("/{code}/leave")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void leaveRoom(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		gameRoomService.leaveRoom(playerId, code);
	}

	@GetMapping("/{code}")
	public RoomStateResponse getRoom(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.getRoomState(code, playerId);
	}

	@PostMapping("/{code}/start")
	public RoomStateResponse startRoom(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.startGame(playerId, code);
	}

	@PostMapping("/{code}/begin-playing")
	public RoomStateResponse beginPlaying(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.beginPlaying(playerId, code);
	}

	@PostMapping("/{code}/answer")
	public RoomStateResponse answer(
			@PathVariable String code,
			@Valid @RequestBody SubmitAnswerRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.submitAnswer(playerId, code, request.optionIndex());
	}

	@PostMapping("/{code}/ack-answer-reveal")
	public RoomStateResponse ackAnswerReveal(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.acknowledgeAnswerReveal(playerId, code);
	}

	@PostMapping("/{code}/tick")
	public RoomStateResponse tick(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.tickRound(playerId, code);
	}

	@PostMapping("/{code}/trick")
	public RoomStateResponse applyTrick(
			@PathVariable String code,
			@Valid @RequestBody ApplyTrickRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.applyTrick(playerId, code, request);
	}

	@PostMapping("/{code}/traitor-ui")
	public RoomStateResponse toggleTraitorUi(
			@PathVariable String code,
			@Valid @RequestBody ToggleTraitorUiRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.toggleTraitorUi(playerId, code, request);
	}

	@PostMapping("/{code}/vote")
	public RoomStateResponse vote(
			@PathVariable String code,
			@Valid @RequestBody VotePlayerRequest request,
			@AuthenticationPrincipal Long playerId
	) {
		return gameRoomService.submitVote(playerId, code, request);
	}

	@PostMapping("/{code}/ack-ejection")
	public RoomStateResponse ackEjection(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.acknowledgeEjection(playerId, code);
	}

	@PostMapping("/{code}/next-round")
	public RoomStateResponse nextRound(@PathVariable String code, @AuthenticationPrincipal Long playerId) {
		return gameRoomService.advanceAfterVoting(playerId, code);
	}
}
