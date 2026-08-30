package org.ipn.mx.among.bugs.repository.game;

import org.ipn.mx.among.bugs.domain.entity.GameRoom;
import org.ipn.mx.among.bugs.domain.entity.enums.RoomStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GameRoomRepository extends JpaRepository<GameRoom, Long> {

	Optional<GameRoom> findByCode(String code);

	Optional<GameRoom> findByCodeAndStatusNot(String code, RoomStatus status);

	boolean existsByCode(String code);

	List<GameRoom> findByStatusOrderByCreatedAtDesc(RoomStatus status);
}
