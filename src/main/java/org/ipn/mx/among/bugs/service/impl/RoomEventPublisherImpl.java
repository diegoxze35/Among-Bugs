package org.ipn.mx.among.bugs.service.impl;

import lombok.RequiredArgsConstructor;
import org.ipn.mx.among.bugs.domain.dto.response.game.PlayQuestionResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.RoomStateResponse;
import org.ipn.mx.among.bugs.domain.dto.response.game.TrickAppliedEvent;
import org.ipn.mx.among.bugs.service.RoomEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RoomEventPublisherImpl implements RoomEventPublisher {

	private final SimpMessagingTemplate messagingTemplate;

	@Override
	public void publishRoomUpdate(String roomCode, RoomStateResponse state) {
		messagingTemplate.convertAndSend("/topic/room/" + roomCode, state);
	}

	@Override
	public void publishPersonalQuestion(String roomCode, Long playerId, PlayQuestionResponse question) {
		messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/player/" + playerId, question);
	}

	@Override
	public void publishTrickApplied(TrickAppliedEvent event) {
		messagingTemplate.convertAndSend("/topic/room/" + event.roomCode() + "/tricks", event);
	}
}
