package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

public interface SpringDataPasskeyUserRepository extends Repository<PasskeyUserEntity, byte[]> {
	Optional<PasskeyUserEntity> findByAccountId(long accountId);

	Optional<PasskeyUserEntity> findById(byte[] userHandle);
}
