package nl.tufa.poc.bme680.identity.domain.port;

import java.util.Optional;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;

public interface PasskeyFeatureRepository {
	Optional<PasskeyFeatures> find();

	void insert(PasskeyFeatures features);

	boolean update(long expectedRevision, PasskeyFeatures features);
}
