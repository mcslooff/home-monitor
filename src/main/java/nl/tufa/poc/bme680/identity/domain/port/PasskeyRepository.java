package nl.tufa.poc.bme680.identity.domain.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

/** Mutations run inside the same account-administration transaction as account lifecycle changes. */
public interface PasskeyRepository {
	Optional<PasskeyBytes> findUserHandle(long accountId);

	void insertUserHandle(long accountId, PasskeyBytes handle, Instant createdAt);

	List<PasskeyCredential> findActive(long accountId);

	Optional<PasskeyCredential> findActiveById(PasskeyBytes credentialId);

	Optional<Long> findAccountId(PasskeyBytes userHandle);

	boolean isCredentialIdReserved(PasskeyBytes credentialId);

	void insert(PasskeyCredential credential);

	/** Compare-and-update only; never inserts or changes binding/registration material. */
	boolean updateUsage(PasskeyBytes credentialId, long expectedVersion, long signatureCount,
			boolean uvInitialized, boolean backupState, Instant lastUsedAt);

	boolean rename(PasskeyBytes credentialId, long expectedVersion, String label);

	/** Retains the identifier/binding tombstone, clears public registration material. */
	boolean revoke(PasskeyBytes credentialId, long expectedVersion, Instant revokedAt);
}
