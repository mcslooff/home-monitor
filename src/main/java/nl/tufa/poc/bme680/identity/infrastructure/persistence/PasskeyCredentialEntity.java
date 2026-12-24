package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.time.Instant;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "passkey_credential")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class PasskeyCredentialEntity {
	@Id
	@Column(name = "credential_id", length = 1023)
	private byte[] credentialId;
	@Column(name = "user_handle", nullable = false, length = 32)
	private byte[] userHandle;
	@JdbcTypeCode(SqlTypes.LONGVARBINARY)
	@Column(name = "public_key", columnDefinition = "BLOB", length = 4096)
	private byte[] publicKey;
	@JdbcTypeCode(SqlTypes.LONGVARBINARY)
	@Column(name = "attestation_object", columnDefinition = "BLOB", length = 32768)
	private byte[] attestationObject;
	@JdbcTypeCode(SqlTypes.LONGVARBINARY)
	@Column(name = "attestation_client_data_json", columnDefinition = "BLOB", length = 8192)
	private byte[] attestationClientDataJson;
	@Column(length = 64)
	private String transports;
	@Column(name = "signature_count", nullable = false)
	private long signatureCount;
	@JdbcTypeCode(SqlTypes.BOOLEAN)
	@Column(name = "uv_initialized", nullable = false)
	private boolean uvInitialized;
	@JdbcTypeCode(SqlTypes.BOOLEAN)
	@Column(name = "backup_eligible", nullable = false)
	private boolean backupEligible;
	@JdbcTypeCode(SqlTypes.BOOLEAN)
	@Column(name = "backup_state", nullable = false)
	private boolean backupState;
	@Column(length = 256)
	private String label;
	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
	@Column(name = "last_used_at")
	private Instant lastUsedAt;
	@Column(name = "revoked_at")
	private Instant revokedAt;
	@Column(nullable = false)
	private long version;
}
