package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "passkey_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class PasskeyUserEntity {
	@Id
	@Column(name = "user_handle", length = 32)
	private byte[] userHandle;

	@Column(name = "account_id")
	private Long accountId;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
}
