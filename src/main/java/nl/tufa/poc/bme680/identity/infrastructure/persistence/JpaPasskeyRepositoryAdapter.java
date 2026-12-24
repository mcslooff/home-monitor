package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class JpaPasskeyRepositoryAdapter implements PasskeyRepository {
	private final SpringDataPasskeyUserRepository handles;
	private final SpringDataPasskeyCredentialRepository credentials;
	private final EntityManager entities;

	@Override
	public Optional<PasskeyBytes> findUserHandle(long accountId) {
		return handles.findByAccountId(accountId).map(row -> new PasskeyBytes(row.getUserHandle()));
	}

	@Override
	public void insertUserHandle(long accountId, PasskeyBytes handle, Instant createdAt) {
		entities.persist(new PasskeyUserEntity(handle.bytes(), accountId, createdAt));
		entities.flush();
	}

	@Override
	public Optional<Long> findAccountId(PasskeyBytes userHandle) {
		return handles.findById(userHandle.bytes()).map(PasskeyUserEntity::getAccountId);
	}

	@Override
	public List<PasskeyCredential> findActive(long accountId) {
		return findUserHandle(accountId).map(handle -> credentials
				.findTop10ByUserHandleAndRevokedAtIsNullOrderByCreatedAtAscCredentialIdAsc(handle.bytes())
				.stream().map(JpaPasskeyRepositoryAdapter::toDomain).toList()).orElseGet(List::of);
	}

	@Override
	public Optional<PasskeyCredential> findActiveById(PasskeyBytes credentialId) {
		return credentials.findByCredentialIdAndRevokedAtIsNull(credentialId.bytes())
				.map(JpaPasskeyRepositoryAdapter::toDomain);
	}

	@Override
	public boolean isCredentialIdReserved(PasskeyBytes credentialId) {
		return credentials.existsById(credentialId.bytes());
	}

	@Override
	public void insert(PasskeyCredential credential) {
		entities.persist(PasskeyCredentialEntity.builder()
				.credentialId(credential.credentialId().bytes()).userHandle(credential.userHandle().bytes())
				.publicKey(credential.publicKey().bytes()).attestationObject(credential.attestationObject().bytes())
				.attestationClientDataJson(credential.attestationClientDataJson().bytes())
				.transports(String.join(",", credential.transports().stream().sorted().toList()))
				.signatureCount(credential.signatureCount()).uvInitialized(credential.uvInitialized())
				.backupEligible(credential.backupEligible()).backupState(credential.backupState())
				.label(credential.label()).createdAt(credential.createdAt()).lastUsedAt(credential.lastUsedAt())
				.version(credential.version()).build());
		entities.flush();
	}

	@Override
	public boolean updateUsage(PasskeyBytes id, long version, long count, boolean uv, boolean backup, Instant used) {
		return credentials.updateUsage(id.bytes(), version, count, uv, backup, used) == 1;
	}

	@Override
	public boolean rename(PasskeyBytes id, long version, String label) {
		return credentials.rename(id.bytes(), version, label) == 1;
	}

	@Override
	public boolean revoke(PasskeyBytes id, long version, Instant revokedAt) {
		return credentials.revoke(id.bytes(), version, revokedAt) == 1;
	}

	private static PasskeyCredential toDomain(PasskeyCredentialEntity row) {
		return PasskeyCredential.builder().credentialId(new PasskeyBytes(row.getCredentialId()))
				.userHandle(new PasskeyBytes(row.getUserHandle())).publicKey(new PasskeyBytes(row.getPublicKey()))
				.attestationObject(new PasskeyBytes(row.getAttestationObject()))
				.attestationClientDataJson(new PasskeyBytes(row.getAttestationClientDataJson()))
				.transports(row.getTransports().isEmpty() ? Set.of() : Set.copyOf(Arrays.asList(row.getTransports().split(","))))
				.signatureCount(row.getSignatureCount()).uvInitialized(row.isUvInitialized())
				.backupEligible(row.isBackupEligible()).backupState(row.isBackupState()).label(row.getLabel())
				.createdAt(row.getCreatedAt()).lastUsedAt(row.getLastUsedAt()).version(row.getVersion()).build();
	}
}
