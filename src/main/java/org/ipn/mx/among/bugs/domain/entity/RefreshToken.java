package org.ipn.mx.among.bugs.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "refresh_tokens")
@Getter
@Setter
@NoArgsConstructor
public class RefreshToken {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "token_id", unique = true, nullable = false)
	private String tokenId;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "player_id", nullable = false)
	private Player player;

	@Column(nullable = false)
	private LocalDateTime expiryDate;

	@Column(nullable = false)
	private boolean revoked;

	public RefreshToken(String tokenId, Player player, LocalDateTime expiryDate) {
		this.tokenId = tokenId;
		this.player = player;
		this.expiryDate = expiryDate;
		this.revoked = false;
	}

}
