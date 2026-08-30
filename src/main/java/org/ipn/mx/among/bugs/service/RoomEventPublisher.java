package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.response.game.PlayQuestionResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomStateResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.TrickAppliedEvent;

public interface RoomEventPublisher {

	void publishRoomUpdate(String roomCode, RoomStateResponse state);

	void publishPersonalQuestion(String roomCode, Long playerId, PlayQuestionResponse question);

	void publishTrickApplied(TrickAppliedEvent event);
}
