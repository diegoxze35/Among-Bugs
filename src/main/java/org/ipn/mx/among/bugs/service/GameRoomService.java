package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.request.game.ApplyTrickRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.CreateRoomRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.ToggleTraitorUiRequest;
import org.ipn.mx.among.bugs.domain.dto.request.game.VotePlayerRequest;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomCreatedResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomStateResponse;

public interface GameRoomService {

	RoomCreatedResponse createRoom(Long playerId, CreateRoomRequest request);

	RoomStateResponse joinRoom(Long playerId, String code);

	RoomStateResponse getRoomState(String code, Long playerId);

	RoomStateResponse startGame(Long playerId, String code);

	RoomStateResponse submitAnswer(Long playerId, String code, int optionIndex);

	RoomStateResponse applyTrick(Long playerId, String code, ApplyTrickRequest request);

	RoomStateResponse toggleTraitorUi(Long playerId, String code, ToggleTraitorUiRequest request);

	RoomStateResponse submitVote(Long playerId, String code, VotePlayerRequest request);

	RoomStateResponse advanceAfterVoting(Long playerId, String code);
}
