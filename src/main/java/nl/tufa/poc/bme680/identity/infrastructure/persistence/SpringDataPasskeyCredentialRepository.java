package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface SpringDataPasskeyCredentialRepository extends Repository<PasskeyCredentialEntity, byte[]> {
	List<PasskeyCredentialEntity> findTop10ByUserHandleAndRevokedAtIsNullOrderByCreatedAtAscCredentialIdAsc(byte[] handle);

	Optional<PasskeyCredentialEntity> findByCredentialIdAndRevokedAtIsNull(byte[] id);

	boolean existsById(byte[] id);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update PasskeyCredentialEntity c set c.signatureCount = :counter, c.uvInitialized = :uv,
			c.backupState = :backup, c.lastUsedAt = :used, c.version = c.version + 1
			where c.credentialId = :id and c.version = :version and c.revokedAt is null
			""")
	int updateUsage(byte[] id, long version, long counter, boolean uv, boolean backup, Instant used);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update PasskeyCredentialEntity c set c.label = :label, c.version = c.version + 1
			where c.credentialId = :id and c.version = :version and c.revokedAt is null
			""")
	int rename(byte[] id, long version, String label);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update PasskeyCredentialEntity c set c.revokedAt = :revoked, c.version = c.version + 1,
			c.publicKey = null, c.attestationObject = null, c.attestationClientDataJson = null,
			c.transports = null, c.label = null
			where c.credentialId = :id and c.version = :version and c.revokedAt is null
			""")
	int revoke(byte[] id, long version, Instant revoked);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update PasskeyCredentialEntity c set c.revokedAt = :revoked, c.version = c.version + 1,
			c.publicKey = null, c.attestationObject = null, c.attestationClientDataJson = null,
			c.transports = null, c.label = null
			where c.revokedAt is null and c.userHandle in
			(select u.userHandle from PasskeyUserEntity u where u.accountId = :accountId)
			""")
	int revokeForAccount(long accountId, Instant revoked);
}
