package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyFeatureRepository;

@Repository
@RequiredArgsConstructor
public class JdbcPasskeyFeatureRepository implements PasskeyFeatureRepository {
	private final JdbcTemplate jdbc;

	@Override
	public Optional<PasskeyFeatures> find() {
		return jdbc.query("SELECT registration_enabled, login_enabled, revision FROM passkey_feature_control WHERE id=1",
				(row, index) -> new PasskeyFeatures(row.getBoolean("registration_enabled"),
						row.getBoolean("login_enabled"), row.getLong("revision"))).stream().findFirst();
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void insert(PasskeyFeatures features) {
		jdbc.update("INSERT INTO passkey_feature_control(id, registration_enabled, login_enabled, revision) VALUES(1,?,?,?)",
				features.registrationEnabled(), features.loginEnabled(), features.revision());
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean update(long expectedRevision, PasskeyFeatures features) {
		return jdbc.update("UPDATE passkey_feature_control SET registration_enabled=?, login_enabled=?, revision=? "
						+ "WHERE id=1 AND revision=?", features.registrationEnabled(), features.loginEnabled(),
				features.revision(), expectedRevision) == 1;
	}
}
