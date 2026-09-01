package org.ipn.mx.among.bugs.repository.auth;

import org.ipn.mx.among.bugs.domain.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

	Optional<RefreshToken> findByTokenIdAndRevokedFalse(String tokenId);

	@Modifying
	@Query("UPDATE RefreshToken rt SET rt.revoked = true WHERE rt.player.id = :playerId AND rt.revoked = false")
	void revokeAllActiveForPlayer(@Param("playerId") Long playerId);

}
