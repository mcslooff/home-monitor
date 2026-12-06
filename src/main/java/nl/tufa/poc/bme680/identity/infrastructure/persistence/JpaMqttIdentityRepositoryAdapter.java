package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;

@Repository
@RequiredArgsConstructor
public class JpaMqttIdentityRepositoryAdapter implements MqttIdentityRepository {
	private final SpringDataMqttIdentityRepository identities;
	private final SpringDataMqttGrantRepository grants;
	private final SpringDataMqttIdentityReservationRepository reservations;

	@Override
	@Transactional
	public MqttIdentity save(MqttIdentity identity) {
		return IdentityPersistenceMapper.toDomain(identities.saveAndFlush(IdentityPersistenceMapper.toEntity(identity)));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<MqttIdentity> findByUsername(String username) {
		return identities.findByUsername(username).map(IdentityPersistenceMapper::toDomain);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<MqttIdentity> findById(long id) {
		return identities.findById(id).map(IdentityPersistenceMapper::toDomain);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<MqttIdentity> findByDeviceId(String deviceId) {
		return identities.findByDeviceId(deviceId).map(IdentityPersistenceMapper::toDomain);
	}

	@Override
	@Transactional(readOnly = true)
	public List<MqttIdentity> findAll() {
		return identities.findAllByOrderByIdAsc().stream().map(IdentityPersistenceMapper::toDomain).toList();
	}

	@Override
	@Transactional
	public void addGrant(MqttGrant grant) {
		grants.saveAndFlush(IdentityPersistenceMapper.toEntity(grant));
	}

	@Override
	@Transactional(readOnly = true)
	public List<MqttGrant> findGrants(long identityId) {
		return grants.findByIdIdentityIdOrderByIdTopicAscIdPermissionAsc(identityId)
				.stream().map(IdentityPersistenceMapper::toDomain).toList();
	}

	@Override
	@Transactional
	public void removeGrant(MqttGrant grant) {
		// MqttGrantEntity.isNew() is always true to enforce insert-only saves.
		// CrudRepository.delete would therefore silently skip an existing grant.
		grants.deleteExactGrant(grant.identityId(), grant.topic(), grant.permission());
	}

	@Override
	@Transactional
	public void deleteIdentity(long identityId) {
		grants.deleteOwnedGrants(identityId);
		identities.deleteById(identityId);
		identities.flush();
	}

	@Override
	@Transactional
	public void reserveDeletedIdentity(String username, String deviceId) {
		reservations.reserve(username, deviceId);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isUsernameReserved(String username) {
		return reservations.existsById(username);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isDeviceIdReserved(String deviceId) {
		return reservations.existsByDeviceId(deviceId);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean hasDeviceHistory(String deviceId) {
		return identities.hasDeviceHistory(deviceId) != 0;
	}
}
